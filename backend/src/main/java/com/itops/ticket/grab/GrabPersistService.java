package com.itops.ticket.grab;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketOperationLog;
import com.itops.ticket.enums.TicketOperation;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.TicketOperationLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 抢单落库：乐观锁更新工单状态 + 写入 GRAB 处理记录（唯一索引兜底），整段在一个事务里。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GrabPersistService {

    public enum PersistResult {
        /** 本次消息成功落库 */
        APPLIED,
        /** 该用户已经成功抢到（重复消息，幂等跳过） */
        ALREADY_APPLIED,
        /** 工单已被其他人处理或状态已变化（冲突） */
        CONFLICT,
        /** 工单不存在 */
        TICKET_NOT_FOUND
    }

    private final TicketMapper ticketMapper;
    private final TicketOperationLogMapper logMapper;

    @Transactional
    public PersistResult persist(Long ticketId, Long userId) {
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            return PersistResult.TICKET_NOT_FOUND;
        }
        if (!Integer.valueOf(TicketStatus.PENDING.getCode()).equals(ticket.getStatus())) {
            return resolveNonPending(ticket, userId);
        }

        // 乐观锁兜底：只有仍为待处理才更新，影响行数为 0 说明被并发修改；抢单即视为首次响应
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, ticketId)
                .eq(Ticket::getStatus, TicketStatus.PENDING.getCode())
                .set(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                .set(Ticket::getHandlerId, userId)
                .setSql("first_response_time = COALESCE(first_response_time, NOW())")
                .set(Ticket::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            Ticket latest = ticketMapper.selectById(ticketId);
            return latest == null ? PersistResult.TICKET_NOT_FOUND : resolveNonPending(latest, userId);
        }

        // 唯一索引 uk_ticket_operation(ticket_id, operation) 兜底消费幂等：
        // 重复消息在此触发 DuplicateKeyException -> 事务回滚 -> 消费端重试 -> 下次走 ALREADY_APPLIED 分支
        TicketOperationLog opLog = new TicketOperationLog();
        opLog.setTicketId(ticketId);
        opLog.setOperatorId(userId);
        opLog.setOperation(TicketOperation.GRAB);
        opLog.setRemark("工程师抢单");
        logMapper.insert(opLog);
        return PersistResult.APPLIED;
    }

    private PersistResult resolveNonPending(Ticket ticket, Long userId) {
        if (Integer.valueOf(TicketStatus.PROCESSING.getCode()).equals(ticket.getStatus())
                && userId.equals(ticket.getHandlerId())) {
            return PersistResult.ALREADY_APPLIED;
        }
        return PersistResult.CONFLICT;
    }
}
