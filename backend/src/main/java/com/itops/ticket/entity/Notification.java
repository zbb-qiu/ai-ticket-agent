package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 站内通知：工单流转、评论、SLA 预警等事件推送给相关人 */
@Data
@TableName("notification")
public class Notification {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** ASSIGN/GRAB/COMMENT/ACCEPT/REJECT/SLA_WARN/SLA_BREACH/REOPEN/MENTION/RATE */
    private String type;

    private String title;

    private String content;

    /** 关联对象类型：TICKET / KB / SYSTEM */
    private String refType;

    private Long refId;

    /** 0 未读 / 1 已读 */
    private Integer readFlag;

    private LocalDateTime createTime;
}
