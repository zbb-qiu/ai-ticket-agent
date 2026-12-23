package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 审批留痕：提交/同意/驳回/撤回全部记录，不可修改 */
@Data
@TableName("approval_record")
public class ApprovalRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long instanceId;

    private Long taskId;

    private Long approverId;

    private String approverName;

    private String action;

    private String comment;

    private LocalDateTime createTime;
}
