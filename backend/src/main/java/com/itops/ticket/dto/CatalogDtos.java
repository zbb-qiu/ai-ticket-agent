package com.itops.ticket.dto;

import java.util.List;
import java.util.Map;

/** 服务目录请求体 */
public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record SaveRequest(String name, String category, String description,
                              List<Map<String, Object>> formSchema,
                              Integer defaultPriority, Long defaultGroupId, Long approvalTemplateId,
                              Boolean enabled, Integer sort) {
    }

    public record StatusRequest(Boolean enabled) {
    }
}
