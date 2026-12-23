package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 变更单（ITIL Change）：草稿 → 待审批 → 已批准 → 实施中 → 已完成，含驳回与取消分支 */
@Data
@TableName("change_request")
public class ChangeRequest {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;

    private String title;

    private String description;

    /** 0标准 1普通 2紧急 */
    private Integer changeType;

    /** 0低 1中 2高 */
    private Integer riskLevel;

    /** 0草稿 1待审批 2已批准 3实施中 4已完成 5已驳回 6已取消 */
    private Integer status;

    private String plan;

    private String rollbackPlan;

    private LocalDateTime windowStart;

    private LocalDateTime windowEnd;

    private Long applicantId;

    private Long implementerId;

    private Long approvalInstanceId;

    private String resultRemark;

    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
