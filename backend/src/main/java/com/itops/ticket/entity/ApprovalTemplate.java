package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批模板：按业务类型（CHANGE 等）定义一条串行审批链 */
@Data
@TableName("approval_template")
public class ApprovalTemplate {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** 业务类型：CHANGE / SERVICE_REQUEST */
    private String bizType;

    private String description;

    private Integer enabled;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
