package com.itops.ticket.change;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.approval.ApprovalCallback;
import com.itops.ticket.approval.ApprovalService;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.ChangeDtos;
import com.itops.ticket.entity.ApprovalTemplateNode;
import com.itops.ticket.entity.ChangeRequest;
import com.itops.ticket.entity.CiItem;
import com.itops.ticket.entity.CiLink;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.ApprovalTemplateNodeMapper;
import com.itops.ticket.mapper.ChangeRequestMapper;
import com.itops.ticket.mapper.CiItemMapper;
import com.itops.ticket.mapper.CiLinkMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.AuditService;
import com.itops.ticket.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 变更管理（ITIL Change）：草稿 → 待审批 → 已批准 → 实施中 → 已完成（驳回/取消分支）。
 * 审批结果通过 {@link ApprovalCallback} 回调推进变更状态，审批引擎不直接操作本表。
 */
@Service
@RequiredArgsConstructor
public class ChangeService implements ApprovalCallback {

    private final ChangeRequestMapper changeMapper;
    private final ApprovalTemplateNodeMapper nodeMapper;
    private final CiItemMapper ciItemMapper;
    private final CiLinkMapper ciLinkMapper;
    private final UserMapper userMapper;
    private final ApprovalService approvalService;
    private final AuditService auditService;
    private final NotificationService notificationService;

    @Override
    public String bizType() {
        return "CHANGE";
    }

    // ==================== 审批回调 ====================

    @Override
    @Transactional
    public void onApproved(Long bizId) {
        ChangeRequest change = require(bizId);
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, bizId).eq(ChangeRequest::getStatus, 1)
                .set(ChangeRequest::getStatus, 2)
                .set(ChangeRequest::getImplementerId,
                        change.getImplementerId() == null ? change.getApplicantId() : change.getImplementerId())
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows > 0) {
            notificationService.notify(change.getApplicantId(), "CHANGE", "变更已批准",
                    "变更 " + change.getCode() + "「" + change.getTitle() + "」审批通过，可开始实施", "CHANGE", bizId);
            auditService.record("CHANGE_APPROVE", "CHANGE", String.valueOf(bizId), "变更审批通过 " + change.getCode());
        }
    }

    @Override
    @Transactional
    public void onRejected(Long bizId) {
        ChangeRequest change = require(bizId);
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, bizId).eq(ChangeRequest::getStatus, 1)
                .set(ChangeRequest::getStatus, 5)
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows > 0) {
            notificationService.notify(change.getApplicantId(), "CHANGE", "变更被驳回",
                    "变更 " + change.getCode() + "「" + change.getTitle() + "」审批被驳回，可修改后重新提交", "CHANGE", bizId);
            auditService.record("CHANGE_REJECT", "CHANGE", String.valueOf(bizId), "变更审批驳回 " + change.getCode());
        }
    }

    @Override
    @Transactional
    public void onWithdrawn(Long bizId) {
        ChangeRequest change = require(bizId);
        changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, bizId).eq(ChangeRequest::getStatus, 1)
                .set(ChangeRequest::getStatus, 0)
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
    }

    // ==================== 查询 ====================

    public PageResult<ChangeRequest> page(String keyword, Integer status, Integer type, long page, long size, LoginUser operator) {
        LambdaQueryWrapper<ChangeRequest> wrapper = new LambdaQueryWrapper<ChangeRequest>()
                .eq(status != null, ChangeRequest::getStatus, status)
                .eq(type != null, ChangeRequest::getChangeType, type)
                .and(StringUtils.hasText(keyword), w -> w.like(ChangeRequest::getTitle, keyword)
                        .or().like(ChangeRequest::getCode, keyword))
                .orderByDesc(ChangeRequest::getCreateTime)
                .orderByDesc(ChangeRequest::getId);
        if (!canSeeAll(operator)) {
            wrapper.and(w -> w.eq(ChangeRequest::getApplicantId, operator.getId())
                    .or().eq(ChangeRequest::getImplementerId, operator.getId()));
        }
        Page<ChangeRequest> result = changeMapper.selectPage(new Page<>(page, size), wrapper);
        return new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    public Map<String, Object> detail(Long id, LoginUser operator) {
        ChangeRequest change = require(id);
        boolean visible = canSeeAll(operator) || operator.hasPerm("change:approve")
                || Objects.equals(change.getApplicantId(), operator.getId())
                || Objects.equals(change.getImplementerId(), operator.getId());
        if (!visible) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, "CHANGE").eq(CiLink::getBizId, id).orderByAsc(CiLink::getId));
        List<CiItem> cis = new ArrayList<>();
        if (!links.isEmpty()) {
            cis = ciItemMapper.selectBatchIds(links.stream().map(CiLink::getCiId).toList());
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("change", change);
        vo.put("cis", cis);
        vo.put("applicantName", username(change.getApplicantId()));
        vo.put("implementerName", username(change.getImplementerId()));
        if (change.getApprovalInstanceId() != null) {
            try {
                vo.put("approval", approvalService.detail(change.getApprovalInstanceId(), operator));
            } catch (BusinessException e) {
                vo.put("approval", null);
            }
        } else {
            vo.put("approval", null);
        }
        return vo;
    }

    // ==================== 写操作 ====================

    @Transactional
    public ChangeRequest create(ChangeDtos.CreateRequest req, LoginUser operator) {
        if (req == null || !StringUtils.hasText(req.title()) || !StringUtils.hasText(req.description())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "标题与变更说明不能为空");
        }
        LocalDateTime start = parseTime(req.windowStart(), "变更窗口开始时间");
        LocalDateTime end = parseTime(req.windowEnd(), "变更窗口结束时间");
        checkWindow(start, end);
        LocalDateTime now = LocalDateTime.now();
        ChangeRequest change = new ChangeRequest();
        change.setCode("TMP-" + System.nanoTime());
        change.setTitle(req.title().trim());
        change.setDescription(req.description().trim());
        change.setChangeType(req.changeType() == null ? 1 : req.changeType());
        change.setRiskLevel(req.riskLevel() == null ? 1 : req.riskLevel());
        change.setStatus(0);
        change.setPlan(req.plan());
        change.setRollbackPlan(req.rollbackPlan());
        change.setWindowStart(start);
        change.setWindowEnd(end);
        change.setApplicantId(operator.getId());
        change.setCreateTime(now);
        change.setUpdateTime(now);
        changeMapper.insert(change);
        change.setCode(String.format("CHG-%04d", change.getId()));
        changeMapper.updateById(change);
        replaceCis(change.getId(), req.ciIds());
        auditService.record("CHANGE_CREATE", "CHANGE", String.valueOf(change.getId()), "创建变更单：" + change.getTitle());
        return change;
    }

    @Transactional
    public ChangeRequest update(Long id, ChangeDtos.UpdateRequest req, LoginUser operator) {
        ChangeRequest change = require(id);
        assertEditable(change, operator);
        LocalDateTime start = parseTime(req.windowStart(), "变更窗口开始时间");
        LocalDateTime end = parseTime(req.windowEnd(), "变更窗口结束时间");
        checkWindow(start, end);
        LambdaUpdateWrapper<ChangeRequest> update = new LambdaUpdateWrapper<ChangeRequest>().eq(ChangeRequest::getId, id);
        if (StringUtils.hasText(req.title())) {
            update.set(ChangeRequest::getTitle, req.title().trim());
        }
        if (StringUtils.hasText(req.description())) {
            update.set(ChangeRequest::getDescription, req.description().trim());
        }
        if (req.changeType() != null) {
            update.set(ChangeRequest::getChangeType, req.changeType());
        }
        if (req.riskLevel() != null) {
            update.set(ChangeRequest::getRiskLevel, req.riskLevel());
        }
        if (req.plan() != null) {
            update.set(ChangeRequest::getPlan, req.plan());
        }
        if (req.rollbackPlan() != null) {
            update.set(ChangeRequest::getRollbackPlan, req.rollbackPlan());
        }
        if (req.windowStart() != null) {
            update.set(ChangeRequest::getWindowStart, start);
        }
        if (req.windowEnd() != null) {
            update.set(ChangeRequest::getWindowEnd, end);
        }
        update.set(ChangeRequest::getUpdateTime, LocalDateTime.now());
        changeMapper.update(null, update);
        if (req.ciIds() != null) {
            replaceCis(id, req.ciIds());
        }
        auditService.record("CHANGE_UPDATE", "CHANGE", String.valueOf(id), "编辑变更单 " + change.getCode());
        return require(id);
    }

    @Transactional
    public ChangeRequest submit(Long id, Long templateId, LoginUser operator) {
        ChangeRequest change = require(id);
        if (!Objects.equals(change.getApplicantId(), operator.getId()) && !operator.isManager()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅申请人可提交审批");
        }
        if (change.getStatus() != 0 && change.getStatus() != 5) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        if (templateId == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择审批模板");
        }
        // 普通/标准变更必须走两级审批；紧急变更允许使用单级简化模板
        Long nodeCount = nodeMapper.selectCount(new LambdaQueryWrapper<ApprovalTemplateNode>()
                .eq(ApprovalTemplateNode::getTemplateId, templateId));
        if (change.getChangeType() != 2 && (nodeCount == null || nodeCount < 2)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "普通/标准变更必须使用两级及以上审批模板");
        }
        if (change.getWindowStart() == null || change.getWindowEnd() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "提交审批前请先设置变更窗口");
        }
        // 同一配置项在重叠窗口内已有在途变更（待审批/已批准/实施中）则拒绝提交，避免变更撞车
        checkWindowConflict(change, linkedCiIds(id));
        var instance = approvalService.start("CHANGE", id, templateId,
                "变更审批：" + change.getCode() + " " + change.getTitle(), operator.getId());
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, id).in(ChangeRequest::getStatus, 0, 5)
                .set(ChangeRequest::getStatus, 1)
                .set(ChangeRequest::getApprovalInstanceId, instance.getId())
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        auditService.record("CHANGE_SUBMIT", "CHANGE", String.valueOf(id), "提交变更审批 " + change.getCode());
        return require(id);
    }

    @Transactional
    public ChangeRequest startImplement(Long id, LoginUser operator) {
        ChangeRequest change = require(id);
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, id).eq(ChangeRequest::getStatus, 2)
                .set(ChangeRequest::getStatus, 3)
                .set(ChangeRequest::getImplementerId,
                        change.getImplementerId() == null ? operator.getId() : change.getImplementerId())
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        auditService.record("CHANGE_START", "CHANGE", String.valueOf(id), "开始实施变更 " + change.getCode());
        return require(id);
    }

    @Transactional
    public ChangeRequest complete(Long id, String resultRemark, LoginUser operator) {
        ChangeRequest change = require(id);
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, id).eq(ChangeRequest::getStatus, 3)
                .set(ChangeRequest::getStatus, 4)
                .set(ChangeRequest::getResultRemark, resultRemark)
                .set(ChangeRequest::getFinishTime, LocalDateTime.now())
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        notificationService.notify(change.getApplicantId(), "CHANGE", "变更已完成",
                "变更 " + change.getCode() + "「" + change.getTitle() + "」已实施完成", "CHANGE", id);
        auditService.record("CHANGE_COMPLETE", "CHANGE", String.valueOf(id), "完成变更 " + change.getCode());
        return require(id);
    }

    @Transactional
    public ChangeRequest cancel(Long id, String remark, LoginUser operator) {
        ChangeRequest change = require(id);
        if (!Objects.equals(change.getApplicantId(), operator.getId()) && !canSeeAll(operator)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅申请人或管理岗可取消变更");
        }
        int status = change.getStatus();
        if (status != 0 && status != 1 && status != 2 && status != 5) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        if (status == 1) {
            // 审批中的变更先撤回审批实例（回调把状态退回草稿），再统一置为已取消
            if (change.getApprovalInstanceId() == null) {
                throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
            }
            approvalService.withdraw(change.getApprovalInstanceId(), operator);
        }
        int rows = changeMapper.update(null, new LambdaUpdateWrapper<ChangeRequest>()
                .eq(ChangeRequest::getId, id).in(ChangeRequest::getStatus, 0, 2, 5)
                .set(ChangeRequest::getStatus, 6)
                .set(ChangeRequest::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID);
        }
        auditService.record("CHANGE_CANCEL", "CHANGE", String.valueOf(id), "取消变更 " + change.getCode());
        return require(id);
    }

    @Transactional
    public void replaceCis(Long changeId, List<Long> ciIds) {
        ciLinkMapper.delete(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, "CHANGE").eq(CiLink::getBizId, changeId));
        if (ciIds == null || ciIds.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (Long ciId : ciIds) {
            if (ciId == null || ciItemMapper.selectById(ciId) == null) {
                continue;
            }
            CiLink link = new CiLink();
            link.setCiId(ciId);
            link.setBizType("CHANGE");
            link.setBizId(changeId);
            link.setCreateTime(now);
            try {
                ciLinkMapper.insert(link);
            } catch (DuplicateKeyException ignored) {
            }
        }
    }

    @Transactional
    public void removeCi(Long changeId, Long ciId, LoginUser operator) {
        ChangeRequest change = require(changeId);
        assertEditable(change, operator);
        ciLinkMapper.delete(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, "CHANGE").eq(CiLink::getBizId, changeId).eq(CiLink::getCiId, ciId));
    }

    // ==================== 内部工具 ====================

    public ChangeRequest require(Long id) {
        ChangeRequest change = changeMapper.selectById(id);
        if (change == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "变更单不存在");
        }
        return change;
    }

    private boolean canSeeAll(LoginUser operator) {
        return operator.isManager() || operator.hasPerm("change:manage");
    }

    private void assertEditable(ChangeRequest change, LoginUser operator) {
        if (!Objects.equals(change.getApplicantId(), operator.getId()) && !canSeeAll(operator)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅申请人或管理岗可编辑变更单");
        }
        if (change.getStatus() != 0 && change.getStatus() != 5) {
            throw new BusinessException(ResultCode.CHANGE_STATUS_INVALID, "仅草稿或已驳回的变更单可编辑");
        }
    }

    private void checkWindow(LocalDateTime start, LocalDateTime end) {
        if (start != null && end != null && !end.isAfter(start)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "变更窗口结束时间必须晚于开始时间");
        }
    }

    /** 变更日历：查询与 [start, end] 有交集的变更窗口（排除已取消），供前端排期与冲突预览 */
    public List<Map<String, Object>> calendar(String startText, String endText, LoginUser operator) {
        LocalDateTime start = parseTime(startText, "开始时间");
        LocalDateTime end = parseTime(endText, "结束时间");
        if (start == null) {
            start = LocalDateTime.now();
        }
        if (end == null) {
            end = start.plusDays(14);
        }
        if (!end.isAfter(start)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "结束时间必须晚于开始时间");
        }
        LambdaQueryWrapper<ChangeRequest> wrapper = new LambdaQueryWrapper<ChangeRequest>()
                .isNotNull(ChangeRequest::getWindowStart).isNotNull(ChangeRequest::getWindowEnd)
                // 区间重叠判定：已有开始 < 查询结束 且 已有结束 > 查询开始（半开区间，首尾相接不算重叠）
                .lt(ChangeRequest::getWindowStart, end)
                .gt(ChangeRequest::getWindowEnd, start)
                .ne(ChangeRequest::getStatus, 6)
                .orderByAsc(ChangeRequest::getWindowStart);
        if (!canSeeAll(operator)) {
            wrapper.and(w -> w.eq(ChangeRequest::getApplicantId, operator.getId())
                    .or().eq(ChangeRequest::getImplementerId, operator.getId()));
        }
        List<ChangeRequest> list = changeMapper.selectList(wrapper);
        if (list.isEmpty()) {
            return List.of();
        }
        List<Long> ids = list.stream().map(ChangeRequest::getId).toList();
        List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, "CHANGE").in(CiLink::getBizId, ids));
        Map<Long, List<Long>> ciIdMap = new LinkedHashMap<>();
        for (CiLink link : links) {
            ciIdMap.computeIfAbsent(link.getBizId(), k -> new ArrayList<>()).add(link.getCiId());
        }
        Map<Long, String> ciNames = ciNameMap(links.stream().map(CiLink::getCiId).distinct().toList());
        List<Map<String, Object>> result = new ArrayList<>();
        for (ChangeRequest change : list) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("id", change.getId());
            vo.put("code", change.getCode());
            vo.put("title", change.getTitle());
            vo.put("changeType", change.getChangeType());
            vo.put("riskLevel", change.getRiskLevel());
            vo.put("status", change.getStatus());
            vo.put("windowStart", change.getWindowStart());
            vo.put("windowEnd", change.getWindowEnd());
            vo.put("applicantId", change.getApplicantId());
            List<String> names = ciIdMap.getOrDefault(change.getId(), List.of()).stream()
                    .map(cid -> ciNames.getOrDefault(cid, "CI-" + cid)).toList();
            vo.put("ciNames", names);
            result.add(vo);
        }
        return result;
    }

    private List<Long> linkedCiIds(Long changeId) {
        return ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                        .eq(CiLink::getBizType, "CHANGE").eq(CiLink::getBizId, changeId))
                .stream().map(CiLink::getCiId).distinct().toList();
    }

    private Map<Long, String> ciNameMap(List<Long> ciIds) {
        Map<Long, String> map = new LinkedHashMap<>();
        if (ciIds == null || ciIds.isEmpty()) {
            return map;
        }
        for (CiItem item : ciItemMapper.selectBatchIds(ciIds)) {
            map.put(item.getId(), item.getName());
        }
        return map;
    }

    /**
     * 冲突检测：先按 CI id 升序对本次变更关联的配置项加行锁（SELECT ... FOR UPDATE），
     * 把并发提交同一配置项的请求串行化，避免两个请求同时通过检测（TOCTOU）；
     * 再查时间窗口重叠的在途变更，求关联 CI 交集，非空即冲突。
     */
    private void checkWindowConflict(ChangeRequest change, List<Long> ciIds) {
        if (ciIds.isEmpty()) {
            return;
        }
        List<Long> sortedCiIds = ciIds.stream().sorted().toList();
        ciItemMapper.selectList(new LambdaQueryWrapper<CiItem>()
                .in(CiItem::getId, sortedCiIds).orderByAsc(CiItem::getId).last("FOR UPDATE"));
        List<ChangeRequest> overlapping = changeMapper.selectList(new LambdaQueryWrapper<ChangeRequest>()
                .ne(ChangeRequest::getId, change.getId())
                .in(ChangeRequest::getStatus, 1, 2, 3)
                .isNotNull(ChangeRequest::getWindowStart).isNotNull(ChangeRequest::getWindowEnd)
                .lt(ChangeRequest::getWindowStart, change.getWindowEnd())
                .gt(ChangeRequest::getWindowEnd, change.getWindowStart()));
        if (overlapping.isEmpty()) {
            return;
        }
        List<Long> otherIds = overlapping.stream().map(ChangeRequest::getId).toList();
        List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, "CHANGE").in(CiLink::getBizId, otherIds));
        Map<Long, List<Long>> otherCis = new LinkedHashMap<>();
        for (CiLink link : links) {
            otherCis.computeIfAbsent(link.getBizId(), k -> new ArrayList<>()).add(link.getCiId());
        }
        Map<Long, String> ciNames = ciNameMap(sortedCiIds);
        List<String> conflicts = new ArrayList<>();
        for (ChangeRequest other : overlapping) {
            List<Long> shared = otherCis.getOrDefault(other.getId(), List.of()).stream()
                    .filter(sortedCiIds::contains).distinct().sorted().toList();
            if (shared.isEmpty()) {
                continue;
            }
            String sharedNames = shared.stream()
                    .map(cid -> ciNames.getOrDefault(cid, "CI-" + cid)).reduce((a, b) -> a + "、" + b).orElse("");
            conflicts.add(other.getCode() + "（配置项：" + sharedNames + "）");
        }
        if (!conflicts.isEmpty()) {
            throw new BusinessException(ResultCode.CHANGE_WINDOW_CONFLICT,
                    "变更窗口与在途变更冲突：" + String.join("；", conflicts));
        }
    }

    private LocalDateTime parseTime(String text, String fieldName) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            String normalized = text.trim().replace(' ', 'T');
            if (normalized.length() == 16) {
                normalized = normalized + ":00";
            }
            return LocalDateTime.parse(normalized);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, fieldName + "格式不正确");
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
