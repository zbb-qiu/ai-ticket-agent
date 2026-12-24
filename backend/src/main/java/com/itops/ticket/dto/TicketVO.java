package com.itops.ticket.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class TicketVO {

    private Long id;
    private String title;
    private String description;
    private Integer priority;
    private String priorityName;
    private Integer status;
    private String statusName;
    private String category;
    private Long creatorId;
    private String creatorName;
    private Long handlerId;
    private String handlerName;
    /** 处理组：数据权限与抢单池按此过滤 */
    private Long groupId;
    private String groupName;
    /** AI 分类置信度 0~1 */
    private Double categoryConfidence;
    private Long slaPolicyId;
    private Integer slaStatus;
    private String slaStatusName;
    private Integer satisfaction;
    private String satisfactionTags;
    private Integer reopenCount;
    private String source;
    private String aiSummary;
    private Long aiSuggestedGroup;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime dueTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime firstResponseTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime resolvedTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime updateTime;

    /** v3.0：服务目录来源、动态表单值、父子/合并/告警去重字段 */
    private Long catalogId;

    private String formData;

    private Long parentId;

    private Long mergeIntoId;

    private String alertKey;

    /** 服务目录审批状态：0 无需审批/已通过 1 审批中 2 已驳回 */
    private Integer approvalStatus;

    private Long approvalInstanceId;
}
