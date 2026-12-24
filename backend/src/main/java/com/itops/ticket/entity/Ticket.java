package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ticket")
public class Ticket {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    private String description;

    /** 0 低 / 1 中 / 2 高 / 3 紧急 */
    private Integer priority;

    /** 0 待处理 / 1 处理中 / 2 待验收 / 3 已解决 / 4 已关闭 */
    private Integer status;

    /** AI 分类标签（阶段 4 接入） */
    private String category;

    private Long creatorId;

    /** 处理人：管理员指派或抢单成功时写入 */
    private Long handlerId;

    /** 处理组（department.id）：抢单池与数据权限按此过滤 */
    private Long groupId;

    /** 命中的 SLA 策略 */
    private Long slaPolicyId;

    /** SLA 解决截止时间 */
    private LocalDateTime dueTime;

    /** 首次响应时间（指派/抢单受理时写入） */
    private LocalDateTime firstResponseTime;

    /** 解决时间（提交验收时写入） */
    private LocalDateTime resolvedTime;

    /** 0 正常 / 1 预警 / 2 超时 */
    private Integer slaStatus;

    /** 满意度 1~5 */
    private Integer satisfaction;

    /** 满意度标签，逗号分隔 */
    private String satisfactionTags;

    /** 重开/驳回次数 */
    private Integer reopenCount;

    /** 来源：WEB / AI */
    private String source;

    /** AI 生成的摘要 */
    private String aiSummary;

    /** AI 建议的处理组 */
    private Long aiSuggestedGroup;

    /** AI 分类置信度 0~1 */
    private Double categoryConfidence;

    /** 服务目录项 ID（动态表单提单，普通工单为空） */
    private Long catalogId;

    /** 服务目录动态表单填写值（JSON 文本） */
    private String formData;

    /** 父工单 ID（子任务） */
    private Long parentId;

    /** 被合并到的主工单 ID */
    private Long mergeIntoId;

    /** 告警去重键 alertname|instance */
    private String alertKey;

    /** 服务申请审批状态：0 无需审批/已通过 1 审批中 2 已驳回 */
    private Integer approvalStatus;

    /** 关联的审批实例 ID */
    private Long approvalInstanceId;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
