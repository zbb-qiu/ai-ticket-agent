package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 单据（工单/变更/问题）与配置项的统一关联 */
@Data
@TableName("ci_link")
public class CiLink {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ciId;

    /** TICKET / CHANGE / PROBLEM */
    private String bizType;

    private Long bizId;

    private LocalDateTime createTime;
}
