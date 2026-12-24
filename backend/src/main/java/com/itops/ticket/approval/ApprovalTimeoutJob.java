package com.itops.ticket.approval;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 审批超时扫描定时任务：默认每 60 秒执行一次，按节点 timeoutMinutes 触发催办或自动通过。
 * 具体幂等与流转逻辑在 {@link ApprovalService#scanTimeoutTasks()}，此处只负责调度与异常兜底，
 * 避免一次扫描异常影响后续调度。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovalTimeoutJob {

    private final ApprovalService approvalService;

    @Scheduled(fixedDelayString = "${app.approval.scan-interval-ms:60000}",
            initialDelayString = "${app.approval.scan-initial-delay-ms:30000}")
    public void scan() {
        try {
            Map<String, Object> result = approvalService.scanTimeoutTasks();
            int reminded = ((Number) result.getOrDefault("reminded", 0)).intValue();
            int approved = ((Number) result.getOrDefault("approved", 0)).intValue();
            if (reminded > 0 || approved > 0) {
                log.info("审批超时扫描: scanned={}, reminded={}, approved={}, skipped={}",
                        result.get("scanned"), reminded, approved, result.get("skipped"));
            }
        } catch (Exception e) {
            log.warn("审批超时扫描失败: {}", e.getMessage(), e);
        }
    }
}
