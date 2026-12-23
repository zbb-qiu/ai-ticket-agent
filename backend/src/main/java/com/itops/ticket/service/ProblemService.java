package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.ProblemDtos;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.entity.Problem;
import com.itops.ticket.entity.ProblemTicket;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.KbDocumentMapper;
import com.itops.ticket.mapper.ProblemMapper;
import com.itops.ticket.mapper.ProblemTicketMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 问题管理（ITIL Problem）：新建 → 分析中 → 已解决 → 已关闭。
 * 状态流转全部使用条件更新 WHERE id=? AND status=?，避免并发重复流转。
 */
@Service
@RequiredArgsConstructor
public class ProblemService {

    private final ProblemMapper problemMapper;
    private final ProblemTicketMapper problemTicketMapper;
    private final TicketMapper ticketMapper;
    private final UserMapper userMapper;
    private final KbDocumentMapper kbDocumentMapper;
    private final AuditService auditService;
    private final NotificationService notificationService;

    // ==================== 查询 ====================

    public PageResult<Problem> page(String keyword, Integer status, Integer priority, long page, long size, LoginUser operator) {
        LambdaQueryWrapper<Problem> wrapper = new LambdaQueryWrapper<Problem>()
                .eq(status != null, Problem::getStatus, status)
                .eq(priority != null, Problem::getPriority, priority)
                .and(StringUtils.hasText(keyword), w -> w.like(Problem::getTitle, keyword)
                        .or().like(Problem::getCode, keyword))
                .orderByDesc(Problem::getCreateTime)
                .orderByDesc(Problem::getId);
        // 数据权限：管理岗看全部；工程师看未认领或自己处理的
        if (!canSeeAll(operator)) {
            wrapper.and(w -> w.isNull(Problem::getAssigneeId).or().eq(Problem::getAssigneeId, operator.getId()));
        }
        Page<Problem> result = problemMapper.selectPage(new Page<>(page, size), wrapper);
        return new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    public Map<String, Object> detail(Long id, LoginUser operator) {
        Problem problem = require(id);
        if (!canSeeAll(operator) && problem.getAssigneeId() != null && !Objects.equals(problem.getAssigneeId(), operator.getId())) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        List<ProblemTicket> links = problemTicketMapper.selectList(new LambdaQueryWrapper<ProblemTicket>()
                .eq(ProblemTicket::getProblemId, id).orderByAsc(ProblemTicket::getId));
        List<Map<String, Object>> tickets = new ArrayList<>();
        if (!links.isEmpty()) {
            List<Long> ids = links.stream().map(ProblemTicket::getTicketId).toList();
            Map<Long, Ticket> ticketMap = ticketMapper.selectBatchIds(ids).stream()
                    .collect(Collectors.toMap(Ticket::getId, Function.identity()));
            for (Long tid : ids) {
                Ticket t = ticketMap.get(tid);
                if (t == null) {
                    continue;
                }
                Map<String, Object> brief = new java.util.LinkedHashMap<>();
                brief.put("id", t.getId());
                brief.put("title", t.getTitle());
                brief.put("status", t.getStatus());
                brief.put("priority", t.getPriority());
                brief.put("category", t.getCategory());
                brief.put("createTime", t.getCreateTime());
                tickets.add(brief);
            }
        }
        Map<String, Object> vo = new java.util.LinkedHashMap<>();
        vo.put("problem", problem);
        vo.put("tickets", tickets);
        vo.put("creatorName", username(problem.getCreatorId()));
        vo.put("assigneeName", username(problem.getAssigneeId()));
        return vo;
    }

    // ==================== 写操作 ====================

    @Transactional
    public Problem create(ProblemDtos.CreateRequest req, LoginUser operator) {
        if (req == null || !StringUtils.hasText(req.title()) || !StringUtils.hasText(req.description())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "标题与描述不能为空");
        }
        LocalDateTime now = LocalDateTime.now();
        Problem problem = new Problem();
        // 先写临时编号占位，拿到自增 id 后回填正式编号 PRB-0001，保证编号唯一且可读
        problem.setCode("TMP-" + System.nanoTime());
        problem.setTitle(req.title().trim());
        problem.setDescription(req.description().trim());
        problem.setPriority(req.priority() == null ? 1 : req.priority());
        problem.setCategory(req.category());
        problem.setStatus(0);
        problem.setIsKnownError(0);
        problem.setCreatorId(operator.getId());
        problem.setCreateTime(now);
        problem.setUpdateTime(now);
        problemMapper.insert(problem);
        problem.setCode(String.format("PRB-%04d", problem.getId()));
        problemMapper.updateById(problem);
        auditService.record("PROBLEM_CREATE", "PROBLEM", String.valueOf(problem.getId()), "创建问题单：" + problem.getTitle());
        return problem;
    }

    @Transactional
    public Problem update(Long id, ProblemDtos.UpdateRequest req, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        LambdaUpdateWrapper<Problem> update = new LambdaUpdateWrapper<Problem>().eq(Problem::getId, id);
        if (StringUtils.hasText(req.title())) {
            update.set(Problem::getTitle, req.title().trim());
        }
        if (StringUtils.hasText(req.description())) {
            update.set(Problem::getDescription, req.description().trim());
        }
        if (req.priority() != null) {
            update.set(Problem::getPriority, req.priority());
        }
        if (req.category() != null) {
            update.set(Problem::getCategory, req.category());
        }
        if (req.rootCause() != null) {
            update.set(Problem::getRootCause, req.rootCause());
        }
        if (req.workaround() != null) {
            update.set(Problem::getWorkaround, req.workaround());
        }
        if (req.knownError() != null) {
            update.set(Problem::getIsKnownError, req.knownError() ? 1 : 0);
        }
        update.set(Problem::getUpdateTime, LocalDateTime.now());
        problemMapper.update(null, update);
        auditService.record("PROBLEM_UPDATE", "PROBLEM", String.valueOf(id), "编辑问题单 #" + id);
        return problemMapper.selectById(id);
    }

    @Transactional
    public Problem claim(Long id, LoginUser operator) {
        Problem problem = require(id);
        if (problem.getStatus() != 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        int rows = problemMapper.update(null, new LambdaUpdateWrapper<Problem>()
                .eq(Problem::getId, id).eq(Problem::getStatus, 0)
                .set(Problem::getStatus, 1)
                .set(Problem::getAssigneeId, operator.getId())
                .set(Problem::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        notificationService.notify(problem.getCreatorId(), "PROBLEM", "问题单已被认领",
                "问题 " + problem.getCode() + "「" + problem.getTitle() + "」已由 " + username(operator.getId()) + " 开始分析", "PROBLEM", id);
        auditService.record("PROBLEM_CLAIM", "PROBLEM", String.valueOf(id), "认领问题单 " + problem.getCode());
        return problemMapper.selectById(id);
    }

    @Transactional
    public Problem resolve(Long id, ProblemDtos.ResolveRequest req, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        if (req == null || !StringUtils.hasText(req.rootCause())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "根因分析不能为空");
        }
        int rows = problemMapper.update(null, new LambdaUpdateWrapper<Problem>()
                .eq(Problem::getId, id).eq(Problem::getStatus, 1)
                .set(Problem::getStatus, 2)
                .set(Problem::getRootCause, req.rootCause().trim())
                .set(Problem::getWorkaround, req.workaround())
                .set(Problem::getIsKnownError, Boolean.TRUE.equals(req.knownError()) ? 1 : 0)
                .set(Problem::getAssigneeId, problem.getAssigneeId() == null ? operator.getId() : problem.getAssigneeId())
                .set(Problem::getResolvedTime, LocalDateTime.now())
                .set(Problem::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        notificationService.notify(problem.getCreatorId(), "PROBLEM", "问题单已解决",
                "问题 " + problem.getCode() + "「" + problem.getTitle() + "」已完成根因分析并解决", "PROBLEM", id);
        auditService.record("PROBLEM_RESOLVE", "PROBLEM", String.valueOf(id), "解决问题单 " + problem.getCode());
        return problemMapper.selectById(id);
    }

    @Transactional
    public Problem close(Long id, ProblemDtos.RemarkRequest req, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        int rows = problemMapper.update(null, new LambdaUpdateWrapper<Problem>()
                .eq(Problem::getId, id).eq(Problem::getStatus, 2)
                .set(Problem::getStatus, 3)
                .set(Problem::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        auditService.record("PROBLEM_CLOSE", "PROBLEM", String.valueOf(id), "关闭问题单 " + problem.getCode());
        return problemMapper.selectById(id);
    }

    @Transactional
    public Problem reopen(Long id, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        int rows = problemMapper.update(null, new LambdaUpdateWrapper<Problem>()
                .eq(Problem::getId, id).eq(Problem::getStatus, 2)
                .set(Problem::getStatus, 1)
                .set(Problem::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        auditService.record("PROBLEM_REOPEN", "PROBLEM", String.valueOf(id), "重开问题单 " + problem.getCode());
        return problemMapper.selectById(id);
    }

    @Transactional
    public Problem cancel(Long id, ProblemDtos.RemarkRequest req, LoginUser operator) {
        Problem problem = require(id);
        if (problem.getStatus() != 0 && problem.getStatus() != 1) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        int rows = problemMapper.update(null, new LambdaUpdateWrapper<Problem>()
                .eq(Problem::getId, id).in(Problem::getStatus, 0, 1)
                .set(Problem::getStatus, 3)
                .set(Problem::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PROBLEM_STATUS_INVALID);
        }
        auditService.record("PROBLEM_CANCEL", "PROBLEM", String.valueOf(id), "取消问题单 " + problem.getCode());
        return problemMapper.selectById(id);
    }

    @Transactional
    public int linkTickets(Long id, ProblemDtos.LinkRequest req, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        if (req == null || req.ticketIds() == null || req.ticketIds().isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择要关联的工单");
        }
        int added = 0;
        for (Long ticketId : req.ticketIds()) {
            if (ticketId == null || ticketMapper.selectById(ticketId) == null) {
                continue;
            }
            ProblemTicket link = new ProblemTicket();
            link.setProblemId(id);
            link.setTicketId(ticketId);
            link.setCreateTime(LocalDateTime.now());
            try {
                problemTicketMapper.insert(link);
                added++;
            } catch (DuplicateKeyException ignored) {
                // 已关联过则跳过
            }
        }
        auditService.record("PROBLEM_LINK", "PROBLEM", String.valueOf(id), "关联工单 " + added + " 张");
        return added;
    }

    @Transactional
    public void unlinkTicket(Long id, Long ticketId, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        problemTicketMapper.delete(new LambdaQueryWrapper<ProblemTicket>()
                .eq(ProblemTicket::getProblemId, id).eq(ProblemTicket::getTicketId, ticketId));
        auditService.record("PROBLEM_UNLINK", "PROBLEM", String.valueOf(id), "取消关联工单 #" + ticketId);
    }

    /** 沉淀为知识草稿：不直接进向量库，等待 kb:review 审核通过后由知识库模块索引 */
    @Transactional
    public KbDocument toKb(Long id, LoginUser operator) {
        Problem problem = require(id);
        assertHandler(problem, operator);
        if (!StringUtils.hasText(problem.getRootCause())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请先填写根因分析再沉淀知识");
        }
        StringBuilder content = new StringBuilder();
        content.append("问题：").append(problem.getTitle()).append("\n")
                .append("现象：").append(problem.getDescription()).append("\n")
                .append("根因：").append(problem.getRootCause()).append("\n");
        if (StringUtils.hasText(problem.getWorkaround())) {
            content.append("规避方案：").append(problem.getWorkaround()).append("\n");
        }
        String baseName = "问题 " + problem.getCode() + " " + problem.getTitle();
        if (baseName.length() > 190) {
            baseName = baseName.substring(0, 190);
        }
        String docName = baseName;
        int suffix = 1;
        while (kbDocumentMapper.selectCount(new LambdaQueryWrapper<KbDocument>().eq(KbDocument::getDocName, docName)) > 0) {
            docName = baseName + "-" + (++suffix);
        }
        LocalDateTime now = LocalDateTime.now();
        KbDocument doc = new KbDocument();
        doc.setDocName(docName);
        doc.setCategory(StringUtils.hasText(problem.getCategory()) ? problem.getCategory() : "问题根因");
        // status=0 停用 + review_status=0 待审核：双重保证草稿不会被检索到
        doc.setStatus(0);
        doc.setReviewStatus(0);
        doc.setSourceType("PROBLEM");
        doc.setSourceId(id);
        doc.setVersion(1);
        doc.setChunkCount(0);
        doc.setUploaderId(operator.getId());
        doc.setContent(content.toString());
        doc.setCreateTime(now);
        doc.setUpdateTime(now);
        kbDocumentMapper.insert(doc);
        auditService.record("PROBLEM_TO_KB", "PROBLEM", String.valueOf(id), "沉淀知识草稿：" + docName);
        return doc;
    }

    // ==================== 内部工具 ====================

    public Problem require(Long id) {
        Problem problem = problemMapper.selectById(id);
        if (problem == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "问题单不存在");
        }
        return problem;
    }

    private boolean canSeeAll(LoginUser operator) {
        return operator.isManager() || operator.hasPerm("problem:manage");
    }

    private void assertHandler(Problem problem, LoginUser operator) {
        boolean allowed = operator.isManager() || operator.hasPerm("problem:manage")
                || Objects.equals(problem.getCreatorId(), operator.getId())
                || Objects.equals(problem.getAssigneeId(), operator.getId());
        if (!allowed) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅创建人、处理人或管理岗可操作该问题单");
        }
    }

    private String username(Long userId) {
        if (userId == null) {
            return null;
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return null;
        }
        return StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
    }
}
