package com.itops.ticket.service;

import com.itops.ticket.entity.AuditLog;
import com.itops.ticket.mapper.AuditLogMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 审计日志：记录关键写操作（工单流转、权限变更、SLA 配置、知识库维护）。
 * 审计写入失败只记日志，不能影响业务主流程。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogMapper auditLogMapper;

    public void record(String action, String targetType, String targetId, String detail) {
        try {
            AuditLog auditLog = new AuditLog();
            try {
                LoginUser operator = SecurityUtils.getLoginUser();
                auditLog.setOperatorId(operator.getId());
                auditLog.setOperatorName(operator.getUsername());
            } catch (Exception ignored) {
                // 定时任务/异步消费等无登录上下文场景，记为系统操作
                auditLog.setOperatorId(0L);
                auditLog.setOperatorName("SYSTEM");
            }
            auditLog.setAction(action);
            auditLog.setTargetType(targetType);
            auditLog.setTargetId(targetId);
            auditLog.setDetail(detail != null && detail.length() > 950 ? detail.substring(0, 950) : detail);
            auditLog.setIp(currentIp());
            auditLogMapper.insert(auditLog);
        } catch (Exception e) {
            log.warn("审计日志写入失败: action={}, target={}#{}, reason={}", action, targetType, targetId, e.getMessage());
        }
    }

    private String currentIp() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return null;
            }
            HttpServletRequest request = attrs.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        } catch (Exception e) {
            return null;
        }
    }
}
