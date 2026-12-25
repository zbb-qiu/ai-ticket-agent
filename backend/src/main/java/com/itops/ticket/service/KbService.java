package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.ai.AgentClient;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.entity.KbGap;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.KbDocumentMapper;
import com.itops.ticket.mapper.KbGapMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库管理：DB 存元数据与原文（kb_document），Qdrant 存向量（由 Python Agent 维护）。
 * 支持上传/覆盖、分类、启停（停用即从向量库删除）、重新索引、检索测试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KbService {

    private static final Set<String> ALLOWED_EXT = Set.of("txt", "md", "markdown");
    private static final long MAX_BYTES = 2 * 1024 * 1024;

    private final KbDocumentMapper kbDocumentMapper;
    private final KbGapMapper kbGapMapper;
    private final UserMapper userMapper;
    private final AgentClient agentClient;
    private final AuditService auditService;

    public List<Map<String, Object>> list() {
        List<KbDocument> docs = kbDocumentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .orderByDesc(KbDocument::getUpdateTime).orderByDesc(KbDocument::getId));
        return toVoList(docs);
    }

    /** 知识缺口列表（v3.3）：AI 检索未命中/低置信度的问题，按时间倒序，供补充文档 */
    public List<Map<String, Object>> gaps(int limit) {
        int size = Math.max(1, Math.min(limit, 200));
        List<KbGap> list = kbGapMapper.selectList(new LambdaQueryWrapper<KbGap>()
                .eq(KbGap::getResolved, 0)
                .orderByDesc(KbGap::getCreateTime).orderByDesc(KbGap::getId)
                .last("LIMIT " + size));
        Set<Long> userIds = list.stream().map(KbGap::getUserId).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = userIds.isEmpty() ? Map.of() : userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId, u -> StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername()));
        return list.stream().map(g -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", g.getId());
            item.put("question", g.getQuestion());
            item.put("score", g.getScore());
            item.put("userId", g.getUserId());
            item.put("userName", g.getUserId() == null ? null : names.get(g.getUserId()));
            item.put("createTime", g.getCreateTime());
            return item;
        }).toList();
    }

    /** 标记知识缺口已处理（补完文档后调用） */
    @Transactional
    public Map<String, Object> resolveGap(Long id, LoginUser operator) {
        KbGap gap = kbGapMapper.selectById(id);
        if (gap == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "知识缺口不存在");
        }
        gap.setResolved(1);
        kbGapMapper.updateById(gap);
        auditService.record("KB_GAP_RESOLVE", "KB_GAP", String.valueOf(id), "标记知识缺口已处理：" + gap.getQuestion());
        return Map.of("id", id, "resolved", 1);
    }

    /** 待审核草稿列表（v3.1-K）：仅 review_status=0 的文档 */
    public List<Map<String, Object>> drafts() {
        List<KbDocument> docs = kbDocumentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getReviewStatus, 0)
                .orderByDesc(KbDocument::getUpdateTime).orderByDesc(KbDocument::getId));
        return toVoList(docs);
    }

    /** 审核通过：置为已发布并启用，同时触发 Agent 写入向量库（失败则整体失败，避免有状态无向量） */
    @Transactional
    public Map<String, Object> approve(Long id, LoginUser operator) {
        KbDocument doc = requireDoc(id);
        if (Integer.valueOf(1).equals(doc.getReviewStatus())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档已发布，无需重复审核");
        }
        if (!StringUtils.hasText(doc.getContent())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档缺少原文，无法发布");
        }
        Map<String, Object> result = agentClient.addDocument(doc.getDocName(), doc.getContent(), doc.getId(),
                StringUtils.hasText(doc.getCategory()) ? doc.getCategory() : "未分类");
        doc.setChunkCount(result.get("chunks") instanceof Number n ? n.intValue() : doc.getChunkCount());
        doc.setReviewStatus(1);
        doc.setStatus(1);
        doc.setReviewerId(operator.getId());
        doc.setReviewRemark(null);
        doc.setUpdateTime(LocalDateTime.now());
        kbDocumentMapper.updateById(doc);
        auditService.record("KB_APPROVE", "KB_DOCUMENT", String.valueOf(id), "审核通过并发布文档 " + doc.getDocName());
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", id);
        vo.put("docName", doc.getDocName());
        vo.put("reviewStatus", 1);
        vo.put("status", 1);
        vo.put("chunks", doc.getChunkCount());
        return vo;
    }

    /** 审核驳回：记录驳回意见，保持停用且不进入向量库 */
    @Transactional
    public Map<String, Object> reject(Long id, String remark, LoginUser operator) {
        KbDocument doc = requireDoc(id);
        if (Integer.valueOf(1).equals(doc.getReviewStatus())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "已发布文档不能驳回");
        }
        doc.setReviewStatus(2);
        doc.setStatus(0);
        doc.setReviewerId(operator.getId());
        doc.setReviewRemark(StringUtils.hasText(remark) ? remark.trim() : "审核未通过");
        doc.setUpdateTime(LocalDateTime.now());
        kbDocumentMapper.updateById(doc);
        auditService.record("KB_REJECT", "KB_DOCUMENT", String.valueOf(id), "驳回文档 " + doc.getDocName());
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", id);
        vo.put("reviewStatus", 2);
        vo.put("reviewRemark", doc.getReviewRemark());
        return vo;
    }

    private List<Map<String, Object>> toVoList(List<KbDocument> docs) {
        Set<Long> uploaderIds = docs.stream().map(KbDocument::getUploaderId).filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> names = uploaderIds.isEmpty() ? Map.of() : userMapper.selectByIds(uploaderIds).stream()
                .collect(Collectors.toMap(User::getId, u -> StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername()));
        return docs.stream().map(doc -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", doc.getId());
            item.put("docName", doc.getDocName());
            item.put("category", doc.getCategory());
            item.put("status", doc.getStatus());
            item.put("version", doc.getVersion());
            item.put("chunkCount", doc.getChunkCount());
            item.put("uploaderId", doc.getUploaderId());
            item.put("uploaderName", doc.getUploaderId() == null ? null : names.get(doc.getUploaderId()));
            item.put("contentLength", doc.getContent() == null ? 0 : doc.getContent().length());
            item.put("reviewStatus", doc.getReviewStatus());
            item.put("sourceType", doc.getSourceType());
            item.put("sourceId", doc.getSourceId());
            item.put("reviewerId", doc.getReviewerId());
            item.put("reviewRemark", doc.getReviewRemark());
            item.put("createTime", doc.getCreateTime());
            item.put("updateTime", doc.getUpdateTime());
            return item;
        }).toList();
    }

    @Transactional
    public Map<String, Object> upload(String originalFilename, byte[] bytes, String category, LoginUser operator) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择要上传的文档文件");
        }
        if (bytes.length > MAX_BYTES) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档不能超过 2MB");
        }
        String fileName = sanitize(originalFilename);
        String ext = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase() : "";
        if (!ALLOWED_EXT.contains(ext)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "仅支持 txt / md 文本文件");
        }
        String content = new String(bytes, StandardCharsets.UTF_8);
        if (!StringUtils.hasText(content)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档内容为空");
        }
        String docCategory = StringUtils.hasText(category) ? category.trim() : "未分类";
        KbDocument existing = kbDocumentMapper.selectOne(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getDocName, fileName).last("LIMIT 1"));
        boolean isNew = existing == null;
        KbDocument doc = isNew ? new KbDocument() : existing;
        if (isNew) {
            doc.setDocName(fileName);
            doc.setVersion(1);
            doc.setStatus(1);
            // 手工上传视为已发布，兼容存量检索逻辑
            doc.setReviewStatus(1);
            doc.setSourceType("MANUAL");
            doc.setCreateTime(LocalDateTime.now());
        } else {
            doc.setVersion(doc.getVersion() == null ? 2 : doc.getVersion() + 1);
            doc.setStatus(1);
        }
        doc.setCategory(docCategory);
        doc.setContent(content);
        doc.setUploaderId(operator.getId());
        doc.setUpdateTime(LocalDateTime.now());
        if (isNew) {
            kbDocumentMapper.insert(doc);
        } else {
            kbDocumentMapper.updateById(doc);
        }

        try {
            Map<String, Object> result = agentClient.addDocument(fileName, content, doc.getId(), docCategory);
            int chunks = result.get("chunks") instanceof Number n ? n.intValue() : 0;
            doc.setChunkCount(chunks);
            kbDocumentMapper.updateById(doc);
            auditService.record(isNew ? "KB_UPLOAD" : "KB_OVERWRITE", "KB_DOCUMENT", String.valueOf(doc.getId()),
                    "文档 " + fileName + "（分类：" + docCategory + "，切片：" + chunks + "）");
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("id", doc.getId());
            vo.put("docName", fileName);
            vo.put("category", docCategory);
            vo.put("chunks", chunks);
            vo.put("version", doc.getVersion());
            return vo;
        } catch (RuntimeException e) {
            // Agent 入库失败：新文档回滚元数据，避免出现「有记录无向量」的脏数据
            if (isNew) {
                kbDocumentMapper.deleteById(doc.getId());
            }
            throw e;
        }
    }

    @Transactional
    public Map<String, Object> setStatus(Long id, int status) {
        KbDocument doc = requireDoc(id);
        if (status != 0 && status != 1) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "status 取值 0 或 1");
        }
        if (status == 0) {
            // 停用：从向量库删除，检索不再命中；原文保留在 DB 便于重新启用
            agentClient.deleteDocument(doc.getDocName());
        } else if (!Integer.valueOf(1).equals(doc.getStatus())) {
            if (!Integer.valueOf(1).equals(doc.getReviewStatus())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "文档尚未审核通过，不能启用");
            }
            if (!StringUtils.hasText(doc.getContent())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "文档缺少原文，无法重建索引");
            }
            Map<String, Object> result = agentClient.addDocument(doc.getDocName(), doc.getContent(), doc.getId(), doc.getCategory());
            doc.setChunkCount(result.get("chunks") instanceof Number n ? n.intValue() : doc.getChunkCount());
        }
        doc.setStatus(status);
        doc.setUpdateTime(LocalDateTime.now());
        kbDocumentMapper.updateById(doc);
        auditService.record(status == 1 ? "KB_ENABLE" : "KB_DISABLE", "KB_DOCUMENT", String.valueOf(id),
                (status == 1 ? "启用" : "停用") + "文档 " + doc.getDocName());
        return Map.of("id", id, "status", status);
    }

    @Transactional
    public Map<String, Object> reindex(Long id) {
        KbDocument doc = requireDoc(id);
        if (!Integer.valueOf(1).equals(doc.getReviewStatus())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档尚未审核通过，不能重建索引");
        }
        if (!StringUtils.hasText(doc.getContent())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文档缺少原文，请重新上传");
        }
        Map<String, Object> result = agentClient.addDocument(doc.getDocName(), doc.getContent(), doc.getId(), doc.getCategory());
        doc.setChunkCount(result.get("chunks") instanceof Number n ? n.intValue() : doc.getChunkCount());
        doc.setVersion(doc.getVersion() == null ? 1 : doc.getVersion() + 1);
        doc.setStatus(1);
        doc.setUpdateTime(LocalDateTime.now());
        kbDocumentMapper.updateById(doc);
        auditService.record("KB_REINDEX", "KB_DOCUMENT", String.valueOf(id), "重建索引 " + doc.getDocName());
        return Map.of("id", id, "chunks", doc.getChunkCount(), "version", doc.getVersion());
    }

    @Transactional
    public void delete(Long id) {
        KbDocument doc = requireDoc(id);
        agentClient.deleteDocument(doc.getDocName());
        kbDocumentMapper.deleteById(id);
        auditService.record("KB_DELETE", "KB_DOCUMENT", String.valueOf(id), "删除文档 " + doc.getDocName());
    }

    public List<Map<String, Object>> search(String question, int topK) {
        if (!StringUtils.hasText(question)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "检索问题不能为空");
        }
        return agentClient.kbSearch(question.trim(), Math.max(1, Math.min(topK, 20)));
    }

    private KbDocument requireDoc(Long id) {
        KbDocument doc = kbDocumentMapper.selectById(id);
        if (doc == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "文档不存在");
        }
        return doc;
    }

    private String sanitize(String rawName) {
        String name = StringUtils.cleanPath(rawName == null ? "" : rawName);
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = (slash >= 0 ? name.substring(slash + 1) : name).trim();
        if (!StringUtils.hasText(name) || name.length() > 200) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文件名不合法或过长");
        }
        return name;
    }
}
