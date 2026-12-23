package com.itops.ticket.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
public class ChatMessageVO {

    private Long id;
    private Long sessionId;
    private String role;
    private String content;
    /** RAG 引用来源：[{doc_name, chunk_index, score, snippet}] */
    private List<Map<String, Object>> sources;
    private Integer feedback;
    private String model;
    private Integer latencyMs;
    private Integer totalTokens;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
}
