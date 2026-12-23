package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批模板节点：nodeNo 串行递增，approverType 决定审批人解析方式 */
@Data
@TableName("approval_template_node")
public class ApprovalTemplateNode {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long templateId;

    private Integer nodeNo;

    private String nodeName;

    /** ROLE / USER / LEADER */
    private String approverType;

    /** 角色 code / 用户 id / 空表示申请人所在处理组组长 */
    private String approverValue;

    private LocalDateTime createTime;
}
