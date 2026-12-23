package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 自动化执行日志：uk(rule_id, ticket_id, trigger_event) 保证同规则同工单同事件只执行一次 */
@Data
@TableName("automation_log")
public class AutomationLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ruleId;

    private String ruleName;

    private Long ticketId;

    private String triggerEvent;

    private Integer matched;

    private String actionResult;

    private Integer success;

    private LocalDateTime createTime;
}
