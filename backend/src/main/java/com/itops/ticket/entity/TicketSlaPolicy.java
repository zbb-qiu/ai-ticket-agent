package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** SLA 策略：按优先级匹配，决定首次响应与解决时限（分钟） */
@Data
@TableName("ticket_sla_policy")
public class TicketSlaPolicy {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** 0 低 / 1 中 / 2 高 / 3 紧急 */
    private Integer priority;

    private Integer responseMinutes;

    private Integer resolveMinutes;

    /** 1 启用 / 0 停用 */
    private Integer enabled;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
