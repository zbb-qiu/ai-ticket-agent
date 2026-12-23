package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 知识库文档元数据：向量数据在 Qdrant，这里存分类、启停、版本与原文（供重索引） */
@Data
@TableName("kb_document")
public class KbDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String docName;

    private String category;

    /** 1 启用 / 0 停用（停用时从向量库删除，重新启用时用原文重建） */
    private Integer status;

    private Integer version;

    private Integer chunkCount;

    private Long uploaderId;

    /** 原始文本：重索引/停用后恢复向量化需要 */
    private String content;

    /** 审核状态：0 待审核 / 1 已发布 / 2 已驳回（仅 1 且 status=1 的文档参与检索） */
    private Integer reviewStatus;

    /** 来源：MANUAL 手工上传 / TICKET 工单沉淀 / PROBLEM 问题沉淀 */
    private String sourceType;

    private Long sourceId;

    private Long reviewerId;

    private String reviewRemark;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
