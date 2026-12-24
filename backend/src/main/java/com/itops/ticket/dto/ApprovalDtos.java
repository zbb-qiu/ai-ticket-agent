package com.itops.ticket.dto;

import java.util.List;

/** 审批引擎请求体 */
public final class ApprovalDtos {

    private ApprovalDtos() {
    }

    public record NodeRequest(String nodeName, String approverType, String approverValue,
                              Integer timeoutMinutes, String timeoutAction) {
    }

    public record TemplateRequest(String name, String bizType, String description, Boolean enabled,
                                  List<NodeRequest> nodes) {
    }

    public record ActionRequest(String comment) {
    }

    public record StatusRequest(Boolean enabled) {
    }
}
