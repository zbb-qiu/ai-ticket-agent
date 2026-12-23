package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.automation.AutomationService;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketOperationLog;
import com.itops.ticket.entity.TicketSlaPolicy;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.enums.TicketOperation;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.TicketOperationLogMapper;
import com.itops.ticket.mapper.TicketSlaPolicyMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.sla.SlaDelayProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * SLA 服务：
 * - 建单时按优先级匹配策略，计算 due_time；
 * - RocketMQ 延时消息在「到期前 20%」发预警、在「到期」发超时升级；
 * - @Scheduled 每 60s 兜底扫描，防消息丢失；同时处理「待验收超 3 天自动验收」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlaService {

    public static final String LEVEL_WARN = "WARN";
    public static final String LEVEL_BREACH = "BREACH";

    /** 待验收超过 3 天自动验收通过 */
    private static final int AUTO_ACCEPT_DAYS = 3;
    /** 预警点：到期前 20%（即总时长的 80% 处） */
    private static final double WARN_RATIO = 0.8;

    private final TicketSlaPolicyMapper policyMapper;
    private final TicketMapper ticketMapper;
    private final TicketOperationLogMapper logMapper;
    private final TicketCache ticketCache;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final ObjectProvider<SlaDelayProducer> producerProvider;
    /** 延迟解析，避免与 TicketService/AutomationService 形成构造期循环依赖 */
    private final ObjectProvider<AutomationService> automationServiceProvider;

    /** 建单时套用 SLA 策略：写入策略 id、截止时间，初始状态正常 */
    public void applyPolicy(Ticket ticket) {
        TicketSlaPolicy policy = matchPolicy(ticket.getPriority());
        if (policy == null) {
            return;
        }
        LocalDateTime base = ticket.getCreateTime() == null ? LocalDateTime.now() : ticket.getCreateTime();
        ticket.setSlaPolicyId(policy.getId());
        ticket.setDueTime(base.plusMinutes(policy.getResolveMinutes()));
        ticket.setSlaStatus(0);
    }

    public TicketSlaPolicy matchPolicy(Integer priority) {
        return policyMapper.selectOne(new LambdaQueryWrapper<TicketSlaPolicy>()
                .eq(TicketSlaPolicy::getEnabled, 1)
                .eq(TicketSlaPolicy::getPriority, priority)
                .orderByDesc(TicketSlaPolicy::getId)
                .last("LIMIT 1"));
    }

    /** 预警时间 = 创建时间 + 解决时限 × 80% */
    public LocalDateTime warnTime(Ticket ticket) {
        if (ticket.getDueTime() == null || ticket.getCreateTime() == null) {
            return null;
        }
        long totalMinutes = Duration.between(ticket.getCreateTime(), ticket.getDueTime()).toMinutes();
        return ticket.getCreateTime().plusMinutes((long) (totalMinutes * WARN_RATIO));
    }

    /** 建单事务提交后投递两条延时消息（预警 + 超时） */
    public void scheduleAfterCommit(Long ticketId) {
        SlaDelayProducer producer = producerProvider.getIfAvailable();
        if (producer == null) {
            return;
        }
        Runnable send = () -> {
            try {
                Ticket ticket = ticketMapper.selectById(ticketId);
                if (ticket == null || ticket.getDueTime() == null) {
                    return;
                }
                LocalDateTime now = LocalDateTime.now();
                LocalDateTime warnAt = warnTime(ticket);
                long warnDelay = warnAt == null ? 0 : Duration.between(now, warnAt).toMillis();
                long breachDelay = Duration.between(now, ticket.getDueTime()).toMillis();
                if (warnDelay > 0) {
                    producer.send(ticketId, LEVEL_WARN, warnDelay);
                }
                if (breachDelay > 0) {
                    producer.send(ticketId, LEVEL_BREACH, breachDelay);
                }
            } catch (Exception e) {
                // SLA 调度失败不影响建单，兜底扫描任务会补发
                log.warn("SLA 延时消息发送失败（由扫描兜底）: ticketId={}, reason={}", ticketId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    /** 处理延时消息：未到时刻则按剩余时间重投（链式延时），已到时刻则推进 SLA 状态 */
    public void handleDelayEvent(Long ticketId, String level) {
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        if (LEVEL_WARN.equals(level)) {
            LocalDateTime warnAt = warnTime(ticket);
            if (warnAt != null && now.isBefore(warnAt)) {
                reschedule(ticketId, LEVEL_WARN, Duration.between(now, warnAt).toMillis());
                return;
            }
            applyWarn(ticket);
        } else if (LEVEL_BREACH.equals(level)) {
            if (ticket.getDueTime() != null && now.isBefore(ticket.getDueTime())) {
                reschedule(ticketId, LEVEL_BREACH, Duration.between(now, ticket.getDueTime()).toMillis());
                return;
            }
            applyBreach(ticket);
        }
    }

    private void reschedule(Long ticketId, String level, long remainingMillis) {
        SlaDelayProducer producer = producerProvider.getIfAvailable();
        if (producer == null || remainingMillis <= 0) {
            return;
        }
        try {
            producer.send(ticketId, level, remainingMillis);
        } catch (Exception e) {
            log.warn("SLA 延时消息重投失败: ticketId={}, level={}, reason={}", ticketId, level, e.getMessage());
        }
    }

    /** 预警：条件更新保证幂等（sla_status 0→1 只会成功一次） */
    public boolean applyWarn(Ticket ticket) {
        if (ticket.getSlaStatus() != null && ticket.getSlaStatus() >= 1) {
            return false;
        }
        if (ticketMapper.advanceSlaStatus(ticket.getId(), 1) == 0) {
            return false;
        }
        String msg = "工单 #" + ticket.getId() + "「" + ticket.getTitle() + "」即将超时，截止 "
                + (ticket.getDueTime() == null ? "-" : ticket.getDueTime().toString().replace('T', ' '));
        for (Long userId : slaRecipients(ticket)) {
            notificationService.notify(userId, "SLA_WARN", "SLA 即将超时预警", msg, "TICKET", ticket.getId());
        }
        auditService.record("SLA_WARN", "TICKET", String.valueOf(ticket.getId()), msg);
        ticketCache.evict(ticket.getId());
        log.info("SLA 预警: ticketId={}, dueTime={}", ticket.getId(), ticket.getDueTime());
        fireSlaWarning(ticket.getId());
        return true;
    }

    private void fireSlaWarning(Long ticketId) {
        AutomationService automationService = automationServiceProvider.getIfAvailable();
        if (automationService == null) {
            return;
        }
        try {
            automationService.onEvent(AutomationService.EVENT_SLA_WARNING, ticketId);
        } catch (Exception e) {
            log.warn("SLA 预警自动化规则执行失败（不影响主流程）: ticketId={}, reason={}", ticketId, e.getMessage());
        }
    }

    /** 超时升级：条件更新保证幂等（sla_status →2 只会成功一次） */
    public boolean applyBreach(Ticket ticket) {
        if (ticket.getSlaStatus() != null && ticket.getSlaStatus() >= 2) {
            return false;
        }
        if (ticketMapper.advanceSlaStatus(ticket.getId(), 2) == 0) {
            return false;
        }
        String msg = "工单 #" + ticket.getId() + "「" + ticket.getTitle() + "」已超过 SLA 解决时限";
        for (Long userId : slaRecipients(ticket)) {
            notificationService.notify(userId, "SLA_BREACH", "SLA 超时升级", msg, "TICKET", ticket.getId());
        }
        auditService.record("SLA_BREACH", "TICKET", String.valueOf(ticket.getId()), msg);
        ticketCache.evict(ticket.getId());
        log.warn("SLA 超时: ticketId={}, dueTime={}", ticket.getId(), ticket.getDueTime());
        fireSlaWarning(ticket.getId());
        return true;
    }

    /** 兜底扫描：每 60s 检查即将预警/已超时的工单，并处理待验收超时自动验收 */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public void scan() {
        try {
            scanSla();
            autoAcceptExpired();
        } catch (Exception e) {
            log.error("SLA 兜底扫描异常", e);
        }
    }

    void scanSla() {
        List<Ticket> candidates = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .isNotNull(Ticket::getDueTime)
                .in(Ticket::getStatus, TicketStatus.PENDING.getCode(), TicketStatus.PROCESSING.getCode(),
                        TicketStatus.WAITING_ACCEPT.getCode())
                .lt(Ticket::getSlaStatus, 2)
                .orderByAsc(Ticket::getDueTime)
                .last("LIMIT 200"));
        LocalDateTime now = LocalDateTime.now();
        for (Ticket ticket : candidates) {
            if (ticket.getSlaStatus() != null && ticket.getSlaStatus() == 0) {
                LocalDateTime warnAt = warnTime(ticket);
                if (warnAt != null && !now.isBefore(warnAt)) {
                    applyWarn(ticket);
                }
            }
            if (ticket.getDueTime() != null && !now.isBefore(ticket.getDueTime())) {
                applyBreach(ticket);
            }
        }
    }

    /** 待验收超 3 天自动验收通过（状态 2→3），写处理记录并通知处理人/报单人 */
    void autoAcceptExpired() {
        LocalDateTime deadline = LocalDateTime.now().minusDays(AUTO_ACCEPT_DAYS);
        List<Ticket> expired = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getStatus, TicketStatus.WAITING_ACCEPT.getCode())
                .isNotNull(Ticket::getResolvedTime)
                .le(Ticket::getResolvedTime, deadline)
                .last("LIMIT 100"));
        for (Ticket ticket : expired) {
            int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                    .eq(Ticket::getId, ticket.getId())
                    .eq(Ticket::getStatus, TicketStatus.WAITING_ACCEPT.getCode())
                    .set(Ticket::getStatus, TicketStatus.RESOLVED.getCode())
                    .set(Ticket::getUpdateTime, LocalDateTime.now()));
            if (rows == 0) {
                continue;
            }
            TicketOperationLog opLog = new TicketOperationLog();
            opLog.setTicketId(ticket.getId());
            opLog.setOperatorId(0L);
            opLog.setOperation(TicketOperation.ACCEPT);
            opLog.setRemark("待验收超 " + AUTO_ACCEPT_DAYS + " 天，系统自动验收通过");
            logMapper.insert(opLog);
            ticketCache.evict(ticket.getId());
            if (ticket.getHandlerId() != null) {
                notificationService.notify(ticket.getHandlerId(), "ACCEPT", "工单已自动验收",
                        "工单 #" + ticket.getId() + " 超时未验收，系统已自动验收通过", "TICKET", ticket.getId());
            }
            auditService.record("AUTO_ACCEPT", "TICKET", String.valueOf(ticket.getId()), "待验收超时自动通过");
            log.info("待验收超时自动验收: ticketId={}", ticket.getId());
        }
    }

    /** 通知对象：处理人 + 报单人 + 全部主管（去重） */
    private Set<Long> slaRecipients(Ticket ticket) {
        Set<Long> recipients = new LinkedHashSet<>();
        if (ticket.getHandlerId() != null) {
            recipients.add(ticket.getHandlerId());
        }
        if (ticket.getCreatorId() != null) {
            recipients.add(ticket.getCreatorId());
        }
        userMapper.selectList(new LambdaQueryWrapper<User>().eq(User::getRole, Role.SUPERVISOR))
                .forEach(u -> recipients.add(u.getId()));
        return recipients;
    }
}
