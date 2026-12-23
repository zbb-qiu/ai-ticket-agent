package com.itops.ticket.dto;

import java.util.List;

/** 变更管理请求体：时间用字符串接收，服务端兼容 "yyyy-MM-dd HH:mm[:ss]" 与 ISO 格式 */
public final class ChangeDtos {

    private ChangeDtos() {
    }

    public record CreateRequest(String title, String description, Integer changeType, Integer riskLevel,
                                String plan, String rollbackPlan, String windowStart, String windowEnd,
                                List<Long> ciIds) {
    }

    public record UpdateRequest(String title, String description, Integer changeType, Integer riskLevel,
                                String plan, String rollbackPlan, String windowStart, String windowEnd,
                                List<Long> ciIds) {
    }

    public record SubmitRequest(Long templateId) {
    }

    public record CompleteRequest(String resultRemark) {
    }

    public record RemarkRequest(String remark) {
    }

    public record CiRequest(List<Long> ciIds) {
    }
}
