package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 调用日志：分类/问答/建议/摘要/草稿每次调用留痕，用于可观测与成本分析 */
@Data
@TableName("ai_invocation_log")
public class AiInvocationLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** CLASSIFY / CHAT / SUGGESTION / SUMMARY / REPLY_DRAFT / SIMILAR */
    private String scene;

    private String model;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    private Integer latencyMs;

    /** 1 成功 / 0 失败 */
    private Integer success;

    private String errorMsg;

    private String refId;

    private LocalDateTime createTime;
}
