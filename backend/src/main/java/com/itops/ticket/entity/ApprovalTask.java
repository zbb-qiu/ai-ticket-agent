package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批待办：同一节点多审批人时各生成一条，任一人处理即推进 */
@Data
@TableName("approval_task")
public class ApprovalTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long instanceId;

    private Integer nodeNo;

    private String nodeName;

    private Long approverId;

    /** 0待审批 1已同意 2已驳回 3已失效 */
    private Integer status;

    private String comment;

    private LocalDateTime handledTime;

    private LocalDateTime createTime;
}
