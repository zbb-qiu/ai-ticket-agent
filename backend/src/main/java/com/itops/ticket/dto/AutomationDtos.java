package com.itops.ticket.dto;

import java.util.List;
import java.util.Map;

/** 自动化规则请求体 */
public final class AutomationDtos {

    private AutomationDtos() {
    }

    public record RuleRequest(String name, String description, String triggerEvent,
                              List<Map<String, Object>> conditions, List<Map<String, Object>> actions,
                              Integer priority, Boolean enabled) {
    }

    /** 试运行请求：只判断条件是否匹配，不执行动作 */
    public record TestRequest(List<Map<String, Object>> conditions, Long ticketId) {
    }
}
