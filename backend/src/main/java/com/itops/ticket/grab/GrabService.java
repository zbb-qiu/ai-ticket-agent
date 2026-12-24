package com.itops.ticket.grab;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.GrabResponse;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 抢单同步链路（毫秒级，不碰 MySQL 写库）：
 * ① SET NX EX 幂等键 -> ② Redisson 工单级锁 -> ③ 状态判断（缓存缺失回源 DB）-> ④ 本组校验 -> ⑤ Redis 预占 -> ⑥ 发 RocketMQ 异步落库。
 * 任一步失败都要把已占用的资源还原（幂等键 / 预占），否则用户无法重试或工单被锁死。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.rocketmq.enabled", havingValue = "true", matchIfMissing = true)
public class GrabService {

    /**
     * 不等待锁，tryLock 立即失败：Redisson 带 waitTime 的 tryLock 在抢锁失败后会走 pub/sub 订阅等待，
     * 热点单大量线程同时抢锁时会把尾延迟放大到秒级；实测 waitTime=0（立即返回 40903 让前端重试）延迟最低。
     */
    private static final long LOCK_WAIT_MILLIS = 0L;

    private final GrabStore grabStore;
    private final GrabProducer grabProducer;
    private final TicketMapper ticketMapper;

    public GrabResponse grab(Long ticketId, LoginUser operator) {
        // 只有工程师可以抢单（管理员/主管/普通员工均不可抢）
        if (!operator.isEngineer()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有工程师可以抢单");
        }
        Long userId = operator.getId();
        String traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);

        // ① 锁外预检查（快速失败）：状态缓存已显示被抢走/已处理时直接返回。
        //    热点单 99% 的请求只需 1 次 Redis 读就结束，不占用幂等键也不进锁，避免大量请求在锁上排队
        GrabStatus preCheck = grabStore.getStatus(ticketId);
        if (preCheck != null && preCheck.status() != TicketStatus.PENDING.getCode()) {
            throw new BusinessException(ResultCode.TICKET_ALREADY_GRABBED, "工单已被抢走或不可抢");
        }

        // ② 接口防重：SET NX EX 600，同一用户对同一工单的重复点击直接拦截
        if (!grabStore.tryAcquireIdem(userId, ticketId)) {
            log.info("[traceId={}] 重复抢单被幂等键拦截: ticketId={}, userId={}", traceId, ticketId, userId);
            throw new BusinessException(ResultCode.GRAB_DUPLICATE, "请勿重复提交");
        }

        boolean locked = false;
        try {
            // ③ 工单级分布式锁：不等待，拿不到立即返回 40903 让前端重试（带 waitTime 会走 pub/sub 等待，尾延迟高）
            locked = grabStore.tryLock(ticketId, LOCK_WAIT_MILLIS);
            if (!locked) {
                grabStore.releaseIdem(userId, ticketId);
                log.info("[traceId={}] 获取抢单锁超时: ticketId={}, userId={}", traceId, ticketId, userId);
                throw new BusinessException(ResultCode.GRAB_BUSY, "抢单火爆，请稍后重试");
            }

            // ④ 锁内回源 DB 取最新状态与处理组：状态缓存只做快速失败，最终以 DB 为准（组校验也需要 group_id）
            Ticket ticket = ticketMapper.selectById(ticketId);
            if (ticket == null) {
                grabStore.releaseIdem(userId, ticketId);
                throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
            }
            // 服务目录申请审批中的工单不允许抢单（审批通过后 approval_status 归 0 才可抢）
            if (ticket.getApprovalStatus() != null && ticket.getApprovalStatus() == 1) {
                grabStore.releaseIdem(userId, ticketId);
                throw new BusinessException(ResultCode.TICKET_ALREADY_GRABBED, "服务申请审批中，暂不可抢单");
            }
            GrabStatus status = grabStore.getStatus(ticketId);
            if (status == null || status.status() != ticket.getStatus()) {
                grabStore.initStatus(ticketId, ticket.getStatus(), ticket.getHandlerId());
                status = new GrabStatus(ticket.getStatus(), ticket.getHandlerId());
            }
            if (status.status() != TicketStatus.PENDING.getCode()) {
                // 抢单失败必须释放幂等键，否则用户后续正常重试会被误判为重复提交
                grabStore.releaseIdem(userId, ticketId);
                throw new BusinessException(ResultCode.TICKET_ALREADY_GRABBED, "工单已被抢走或不可抢");
            }
            // 组隔离：工程师只能抢本组工单；未分组（group_id 为空）的工单所有工程师可抢
            if (operator.getDeptId() != null && ticket.getGroupId() != null
                    && !operator.getDeptId().equals(ticket.getGroupId())) {
                grabStore.releaseIdem(userId, ticketId);
                throw new BusinessException(ResultCode.FORBIDDEN, "只能抢本处理组的工单");
            }

            // ⑤ 预占：状态改为处理中 + 记录处理人 + 写入 grab:pending（供补偿任务兜底）
            grabStore.preempt(ticketId, userId);

            // ⑥ 同步发送 MQ 并校验结果；失败回滚预占、释放幂等键
            try {
                SendResult sendResult = grabProducer.sendGrabMessage(new GrabMessage(ticketId, userId, traceId));
                if (sendResult == null || sendResult.getSendStatus() != SendStatus.SEND_OK) {
                    throw new IllegalStateException("RocketMQ 发送状态异常: "
                            + (sendResult == null ? "null" : sendResult.getSendStatus()));
                }
            } catch (Exception e) {
                log.error("[traceId={}] 抢单消息发送失败，回滚预占: ticketId={}, userId={}", traceId, ticketId, userId, e);
                grabStore.rollbackPreempt(ticketId, userId);
                throw new BusinessException(ResultCode.GRAB_FAILED, "抢单失败，请稍后重试");
            }

            log.info("[traceId={}] 抢单预占成功，等待异步落库: ticketId={}, userId={}", traceId, ticketId, userId);
            return new GrabResponse(ticketId, "抢单成功，落库处理中", traceId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            grabStore.releaseIdem(userId, ticketId);
            throw new BusinessException(ResultCode.GRAB_FAILED, "抢单被中断，请重试");
        } finally {
            if (locked) {
                grabStore.unlock(ticketId);
            }
        }
    }
}
