package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识缺口记录：AI 检索未命中或低于阈值时上报的问题。
 * 供管理员按高频问题补充知识库文档，形成「未命中 → 补知识」的闭环。
 */
@Data
@TableName("kb_gap")
public class KbGap {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String question;

    /** 上报时检索到的最高相关度（0 表示完全未命中） */
    private Double score;

    private Long userId;

    /** 0 未处理 / 1 已补充知识 */
    private Integer resolved;

    private LocalDateTime createTime;
}
