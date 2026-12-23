package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI 会话消息：role=user/assistant，sources_json 存 RAG 引用来源 */
@Data
@TableName("chat_message")
public class ChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private String role;

    private String content;

    private String sourcesJson;

    /** 0 无 / 1 有用 / 2 无用 */
    private Integer feedback;

    private String model;

    private Integer latencyMs;

    private Integer totalTokens;

    private LocalDateTime createTime;
}
