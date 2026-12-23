package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 自动化规则：条件 JSON 数组 + 动作 JSON 数组，按 priority 升序执行 */
@Data
@TableName("automation_rule")
public class AutomationRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String description;

    /** TICKET_CREATED / TICKET_SLA_WARNING / TICKET_RESOLVED / TICKET_CLOSED */
    private String triggerEvent;

    private String conditions;

    private String actions;

    private Integer priority;

    private Integer enabled;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
