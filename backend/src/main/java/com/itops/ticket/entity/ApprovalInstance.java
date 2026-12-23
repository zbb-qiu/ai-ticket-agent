package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批实例：一次业务提交对应一条实例，按节点串行推进 */
@Data
@TableName("approval_instance")
public class ApprovalInstance {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long templateId;

    private String bizType;

    private Long bizId;

    private String title;

    /** 0审批中 1已通过 2已驳回 3已撤回 */
    private Integer status;

    private Integer currentNodeNo;

    private Long applicantId;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
