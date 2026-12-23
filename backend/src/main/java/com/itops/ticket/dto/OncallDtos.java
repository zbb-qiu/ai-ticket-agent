package com.itops.ticket.dto;

import java.util.List;

/** 值班排班与技能请求体 */
public final class OncallDtos {

    private OncallDtos() {
    }

    public record ScheduleRequest(Long deptId, String startDate, String endDate,
                                  Long primaryUserId, Long backupUserId, String remark) {
    }

    public record SkillItem(String skillCode, String skillName, Integer level) {
    }

    public record SkillsRequest(List<SkillItem> skills) {
    }
}
