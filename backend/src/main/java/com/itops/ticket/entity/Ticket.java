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

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
