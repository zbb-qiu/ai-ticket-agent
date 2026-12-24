package com.itops.ticket.catalog;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.approval.ApprovalCallback;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketOperationLog;
import com.itops.ticket.enums.TicketOperation;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.TicketOperationLogMapper;
import com.itops.ticket.service.AuditService;
import com.itops.ticket.service.NotificationService;
import com.itops.ticket.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 服务目录审批回调（bizType=SERVICE_REQUEST）：
 * - 通过：审批中的工单 approvalStatus 1→0，进入待处理，可被指派/抢单；
 * - 驳回/撤回：approvalStatus 置 2 且工单自动取消（0→4），写处理记录、通知报单人、清缓存。
 */
@Component
@RequiredArgsConstructor
public class CatalogApprovalCallback implements ApprovalCallback {

    private final TicketMapper ticketMapper;
    private final TicketOperationLogMapper logMapper;
    private final NotificationService notificationService;
    private final TicketCache ticketCache;
    private final StatsService statsService;
    private final AuditService auditService;

    @Override
    public String bizType() {
        return "SERVICE_REQUEST";
    }

    @Override
    @Transactional
    public void onApproved(Long bizId) {
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, bizId)
                .eq(Ticket::getApprovalStatus, 1)
                .set(Ticket::getApprovalStatus, 0)
                .set(Ticket::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            return;
        }
        Ticket ticket = ticketMapper.selectById(bizId);
        addLog(bizId, "服务申请审批通过，进入待处理");
        notifyCreator(ticket, "服务申请审批通过",
                "工单 #" + bizId + "「" + ticket.getTitle() + "」审批通过，已进入待处理");
        ticketCache.evict(bizId);
        statsService.evict();
        auditService.record("CATALOG_APPROVE", "TICKET", String.valueOf(bizId), "服务申请审批通过");
    }

    @Override
    @Transactional
    public void onRejected(Long bizId) {
        cancelAfterApproval(bizId, "服务申请审批驳回，工单自动取消", "服务申请审批被驳回", "CATALOG_REJECT");
    }

    @Override
    @Transactional
    public void onWithdrawn(Long bizId) {
        cancelAfterApproval(bizId, "服务申请审批撤回，工单自动取消", "服务申请审批已撤回", "CATALOG_WITHDRAW");
    }

    private void cancelAfterApproval(Long bizId, String logRemark, String noticeTitle, String auditAction) {
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, bizId)
                .eq(Ticket::getApprovalStatus, 1)
                .eq(Ticket::getStatus, 0)
                .set(Ticket::getApprovalStatus, 2)
                .set(Ticket::getStatus, 4)
                .set(Ticket::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            return;
        }
        Ticket ticket = ticketMapper.selectById(bizId);
        addLog(bizId, logRemark);
        notifyCreator(ticket, noticeTitle, "工单 #" + bizId + "「" + ticket.getTitle() + "」" + noticeTitle);
        ticketCache.evict(bizId);
        statsService.evict();
        auditService.record(auditAction, "TICKET", String.valueOf(bizId), logRemark);
    }

    private void addLog(Long ticketId, String remark) {
        TicketOperationLog log = new TicketOperationLog();
        log.setTicketId(ticketId);
        // 0 表示系统操作，详情时间线展示为「系统」
        log.setOperatorId(0L);
        log.setOperation(TicketOperation.CANCEL);
        log.setRemark(remark);
        log.setCreateTime(LocalDateTime.now());
        logMapper.insert(log);
    }

    private void notifyCreator(Ticket ticket, String title, String content) {
        if (ticket == null || ticket.getCreatorId() == null) {
            return;
        }
        notificationService.notify(ticket.getCreatorId(), "TICKET", title, content, "TICKET", ticket.getId());
    }
}
