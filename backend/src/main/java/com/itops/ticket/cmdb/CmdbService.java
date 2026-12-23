package com.itops.ticket.cmdb;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.CmdbDtos;
import com.itops.ticket.entity.ChangeRequest;
import com.itops.ticket.entity.CiItem;
import com.itops.ticket.entity.CiLink;
import com.itops.ticket.entity.CiRelation;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.mapper.ChangeRequestMapper;
import com.itops.ticket.mapper.CiItemMapper;
import com.itops.ticket.mapper.CiLinkMapper;
import com.itops.ticket.mapper.CiRelationMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * CMDB 配置项：台账 CRUD、关系维护（禁止自关联与成环）、影响分析（反向依赖 BFS 最多 3 层）、
 * 以及工单/变更/问题与配置项的统一关联（ci_link）。
 */
@Service
@RequiredArgsConstructor
public class CmdbService {

    private static final Set<String> CI_TYPES = Set.of("SERVER", "NETWORK", "APP", "DB", "ENDPOINT", "OTHER");
    private static final Set<String> BIZ_TYPES = Set.of("TICKET", "CHANGE", "PROBLEM");
    private static final int MAX_IMPACT_DEPTH = 3;
    private static final int MAX_IMPACT_NODES = 200;

    private final CiItemMapper ciItemMapper;
    private final CiRelationMapper ciRelationMapper;
    private final CiLinkMapper ciLinkMapper;
    private final TicketMapper ticketMapper;
    private final ChangeRequestMapper changeMapper;
    private final AuditService auditService;

    // ==================== 台账 ====================

    public PageResult<CiItem> page(String keyword, String ciType, Integer env, Integer status, long page, long size) {
        LambdaQueryWrapper<CiItem> wrapper = new LambdaQueryWrapper<CiItem>()
                .eq(StringUtils.hasText(ciType), CiItem::getCiType, ciType)
                .eq(env != null, CiItem::getEnv, env)
                .eq(status != null, CiItem::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w.like(CiItem::getName, keyword)
                        .or().like(CiItem::getCiCode, keyword)
                        .or().like(CiItem::getIp, keyword))
                .orderByDesc(CiItem::getId);
        Page<CiItem> result = ciItemMapper.selectPage(new Page<>(page, size), wrapper);
        return new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    /** 台账统计：按类型与环境计数，供页面顶部卡片展示 */
    public Map<String, Object> stats() {
        List<CiItem> all = ciItemMapper.selectList(null);
        Map<String, Integer> byType = new LinkedHashMap<>();
        for (String t : List.of("SERVER", "NETWORK", "APP", "DB", "ENDPOINT", "OTHER")) {
            byType.put(t, 0);
        }
        int[] byEnv = new int[3];
        for (CiItem ci : all) {
            byType.merge(ci.getCiType(), 1, Integer::sum);
            if (ci.getEnv() != null && ci.getEnv() >= 0 && ci.getEnv() < 3) {
                byEnv[ci.getEnv()]++;
            }
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("total", all.size());
        vo.put("byType", byType);
        vo.put("byEnv", Map.of("prod", byEnv[0], "test", byEnv[1], "office", byEnv[2]));
        return vo;
    }

    public Map<String, Object> detail(Long id) {
        CiItem ci = require(id);
        List<CiRelation> relations = ciRelationMapper.selectList(new LambdaQueryWrapper<CiRelation>()
                .eq(CiRelation::getSourceCiId, id).or().eq(CiRelation::getTargetCiId, id).orderByAsc(CiRelation::getId));
        Set<Long> otherIds = new HashSet<>();
        for (CiRelation r : relations) {
            otherIds.add(Objects.equals(r.getSourceCiId(), id) ? r.getTargetCiId() : r.getSourceCiId());
        }
        Map<Long, CiItem> others = new HashMap<>();
        if (!otherIds.isEmpty()) {
            ciItemMapper.selectBatchIds(otherIds).forEach(x -> others.put(x.getId(), x));
        }
        List<Map<String, Object>> relationVos = new ArrayList<>();
        for (CiRelation r : relations) {
            Map<String, Object> vo = new LinkedHashMap<>();
            boolean outgoing = Objects.equals(r.getSourceCiId(), id);
            CiItem other = others.get(outgoing ? r.getTargetCiId() : r.getSourceCiId());
            vo.put("id", r.getId());
            vo.put("direction", outgoing ? "OUT" : "IN");
            vo.put("relationType", r.getRelationType());
            vo.put("ciId", other == null ? null : other.getId());
            vo.put("ciCode", other == null ? null : other.getCiCode());
            vo.put("ciName", other == null ? null : other.getName());
            vo.put("ciType", other == null ? null : other.getCiType());
            relationVos.add(vo);
        }
        List<Map<String, Object>> linked = new ArrayList<>();
        List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getCiId, id).orderByDesc(CiLink::getId));
        for (CiLink link : links) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("bizType", link.getBizType());
            vo.put("bizId", link.getBizId());
            vo.put("title", bizTitle(link.getBizType(), link.getBizId()));
            linked.add(vo);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ci", ci);
        result.put("relations", relationVos);
        result.put("links", linked);
        return result;
    }

    @Transactional
    public CiItem create(CmdbDtos.SaveRequest req, LoginUser operator) {
        if (req == null || !StringUtils.hasText(req.name()) || !CI_TYPES.contains(req.ciType())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "配置项名称不能为空，类型仅支持 " + CI_TYPES);
        }
        LocalDateTime now = LocalDateTime.now();
        CiItem ci = new CiItem();
        ci.setCiCode(StringUtils.hasText(req.ciCode()) ? req.ciCode().trim() : "TMP-" + System.nanoTime());
        ci.setName(req.name().trim());
        ci.setCiType(req.ciType());
        ci.setEnv(req.env() == null ? 0 : req.env());
        ci.setStatus(req.status() == null ? 0 : req.status());
        ci.setOwnerId(req.ownerId() == null ? operator.getId() : req.ownerId());
        ci.setDeptId(req.deptId());
        ci.setLocation(req.location());
        ci.setIp(req.ip());
        ci.setSpec(req.spec());
        ci.setDescription(req.description());
        ci.setCreateTime(now);
        ci.setUpdateTime(now);
        try {
            ciItemMapper.insert(ci);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.CONFLICT, "配置项编号已存在：" + req.ciCode());
        }
        if (!StringUtils.hasText(req.ciCode())) {
            ci.setCiCode(String.format("CI-%04d", ci.getId()));
            ciItemMapper.updateById(ci);
        }
        auditService.record("CI_CREATE", "CI", String.valueOf(ci.getId()), "新增配置项 " + ci.getCiCode() + " " + ci.getName());
        return ci;
    }

    @Transactional
    public CiItem update(Long id, CmdbDtos.SaveRequest req, LoginUser operator) {
        CiItem ci = require(id);
        if (req == null || !StringUtils.hasText(req.name()) || !CI_TYPES.contains(req.ciType())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "配置项名称不能为空，类型不合法");
        }
        LambdaUpdateWrapper<CiItem> update = new LambdaUpdateWrapper<CiItem>().eq(CiItem::getId, id)
                .set(CiItem::getName, req.name().trim())
                .set(CiItem::getCiType, req.ciType())
                .set(CiItem::getEnv, req.env() == null ? ci.getEnv() : req.env())
                .set(CiItem::getStatus, req.status() == null ? ci.getStatus() : req.status())
                .set(CiItem::getOwnerId, req.ownerId() == null ? ci.getOwnerId() : req.ownerId())
                .set(CiItem::getDeptId, req.deptId())
                .set(CiItem::getLocation, req.location())
                .set(CiItem::getIp, req.ip())
                .set(CiItem::getSpec, req.spec())
                .set(CiItem::getDescription, req.description())
                .set(CiItem::getUpdateTime, LocalDateTime.now());
        if (StringUtils.hasText(req.ciCode()) && !req.ciCode().trim().equals(ci.getCiCode())) {
            update.set(CiItem::getCiCode, req.ciCode().trim());
        }
        try {
            ciItemMapper.update(null, update);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.CONFLICT, "配置项编号已存在");
        }
        auditService.record("CI_UPDATE", "CI", String.valueOf(id), "编辑配置项 " + ci.getCiCode());
        return require(id);
    }

    @Transactional
    public void delete(Long id, LoginUser operator) {
        CiItem ci = require(id);
        Long relCount = ciRelationMapper.selectCount(new LambdaQueryWrapper<CiRelation>()
                .eq(CiRelation::getSourceCiId, id).or().eq(CiRelation::getTargetCiId, id));
        Long linkCount = ciLinkMapper.selectCount(new LambdaQueryWrapper<CiLink>().eq(CiLink::getCiId, id));
        if ((relCount != null && relCount > 0) || (linkCount != null && linkCount > 0)) {
            throw new BusinessException(ResultCode.CI_IN_USE);
        }
        ciItemMapper.deleteById(id);
        auditService.record("CI_DELETE", "CI", String.valueOf(id), "删除配置项 " + ci.getCiCode());
    }

    // ==================== 关系 ====================

    @Transactional
    public CiRelation addRelation(Long sourceId, CmdbDtos.RelationRequest req, LoginUser operator) {
        CiItem source = require(sourceId);
        if (req == null || req.targetCiId() == null) {
            throw new BusinessException(ResultCode.CI_RELATION_INVALID, "请选择目标配置项");
        }
        Long targetId = req.targetCiId();
        int relationType = req.relationType() == null ? 0 : req.relationType();
        if (relationType < 0 || relationType > 3) {
            throw new BusinessException(ResultCode.CI_RELATION_INVALID, "关系类型不合法");
        }
        if (Objects.equals(sourceId, targetId)) {
            throw new BusinessException(ResultCode.CI_RELATION_INVALID, "不能与自身建立关系");
        }
        require(targetId);
        // 成环检测：新增 source → target 后，若 target 已能沿关系到达 source，则形成环
        if (reachable(targetId, sourceId)) {
            throw new BusinessException(ResultCode.CI_RELATION_INVALID, "该关系会形成循环依赖");
        }
        CiRelation relation = new CiRelation();
        relation.setSourceCiId(sourceId);
        relation.setTargetCiId(targetId);
        relation.setRelationType(relationType);
        relation.setCreateTime(LocalDateTime.now());
        try {
            ciRelationMapper.insert(relation);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.CI_RELATION_INVALID, "关系已存在");
        }
        auditService.record("CI_RELATION_ADD", "CI", String.valueOf(sourceId),
                "新增关系 " + source.getCiCode() + " → #" + targetId);
        return relation;
    }

    @Transactional
    public void deleteRelation(Long relationId, LoginUser operator) {
        CiRelation relation = ciRelationMapper.selectById(relationId);
        if (relation == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "关系不存在");
        }
        ciRelationMapper.deleteById(relationId);
        auditService.record("CI_RELATION_DELETE", "CI", String.valueOf(relation.getSourceCiId()), "删除关系 #" + relationId);
    }

    /** 从 start 出发沿 source→target 方向 BFS，判断能否到达 goal（用于成环检测） */
    private boolean reachable(Long start, Long goal) {
        Set<Long> visited = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty()) {
            Long cur = queue.poll();
            if (Objects.equals(cur, goal)) {
                return true;
            }
            List<CiRelation> outs = ciRelationMapper.selectList(new LambdaQueryWrapper<CiRelation>()
                    .eq(CiRelation::getSourceCiId, cur));
            for (CiRelation r : outs) {
                if (visited.add(r.getTargetCiId())) {
                    queue.add(r.getTargetCiId());
                }
            }
        }
        return false;
    }

    // ==================== 影响分析 ====================

    /**
     * 影响分析：找出依赖该 CI 的所有下游对象（target→source 反向 BFS，最多 3 层），
     * 并统计这些 CI 上未关闭工单与进行中变更的数量。
     */
    public Map<String, Object> impact(Long id) {
        require(id);
        Map<Long, Integer> depthMap = new LinkedHashMap<>();
        depthMap.put(id, 0);
        Deque<Long> queue = new ArrayDeque<>();
        queue.add(id);
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> edgeKeys = new HashSet<>();
        while (!queue.isEmpty()) {
            Long cur = queue.poll();
            int depth = depthMap.get(cur);
            if (depth >= MAX_IMPACT_DEPTH) {
                continue;
            }
            List<CiRelation> ins = ciRelationMapper.selectList(new LambdaQueryWrapper<CiRelation>()
                    .eq(CiRelation::getTargetCiId, cur));
            for (CiRelation r : ins) {
                Long src = r.getSourceCiId();
                String key = src + "-" + cur + "-" + r.getRelationType();
                if (edgeKeys.add(key)) {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("source", src);
                    e.put("target", cur);
                    e.put("relationType", r.getRelationType());
                    edges.add(e);
                }
                if (!depthMap.containsKey(src) && depthMap.size() < MAX_IMPACT_NODES) {
                    depthMap.put(src, depth + 1);
                    queue.add(src);
                }
            }
        }
        List<CiItem> items = depthMap.size() > 1 ? ciItemMapper.selectBatchIds(depthMap.keySet()) : List.of(require(id));
        Map<Long, CiItem> itemMap = new HashMap<>();
        items.forEach(x -> itemMap.put(x.getId(), x));
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : depthMap.entrySet()) {
            CiItem ci = itemMap.get(entry.getKey());
            if (ci == null) {
                continue;
            }
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", ci.getId());
            n.put("ciCode", ci.getCiCode());
            n.put("name", ci.getName());
            n.put("ciType", ci.getCiType());
            n.put("env", ci.getEnv());
            n.put("depth", entry.getValue());
            nodes.add(n);
        }
        long openTickets = 0;
        long activeChanges = 0;
        if (!depthMap.isEmpty()) {
            List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>().in(CiLink::getCiId, depthMap.keySet()));
            Set<Long> ticketIds = new HashSet<>();
            Set<Long> changeIds = new HashSet<>();
            for (CiLink link : links) {
                if ("TICKET".equals(link.getBizType())) {
                    ticketIds.add(link.getBizId());
                } else if ("CHANGE".equals(link.getBizType())) {
                    changeIds.add(link.getBizId());
                }
            }
            if (!ticketIds.isEmpty()) {
                openTickets = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                                .in(Ticket::getId, ticketIds).in(Ticket::getStatus, 0, 1, 2))
                        .stream().map(Ticket::getId).distinct().count();
            }
            if (!changeIds.isEmpty()) {
                activeChanges = changeMapper.selectList(new LambdaQueryWrapper<ChangeRequest>()
                                .in(ChangeRequest::getId, changeIds).in(ChangeRequest::getStatus, 0, 1, 2, 3))
                        .stream().map(ChangeRequest::getId).distinct().count();
            }
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("rootId", id);
        vo.put("nodes", nodes);
        vo.put("edges", edges);
        vo.put("openTickets", openTickets);
        vo.put("activeChanges", activeChanges);
        return vo;
    }

    // ==================== 单据关联 ====================

    @Transactional
    public CiLink link(CmdbDtos.LinkRequest req) {
        if (req == null || req.ciId() == null || !StringUtils.hasText(req.bizType()) || req.bizId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "参数不完整");
        }
        String bizType = req.bizType().trim().toUpperCase();
        if (!BIZ_TYPES.contains(bizType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "业务类型仅支持 " + BIZ_TYPES);
        }
        require(req.ciId());
        CiLink link = new CiLink();
        link.setCiId(req.ciId());
        link.setBizType(bizType);
        link.setBizId(req.bizId());
        link.setCreateTime(LocalDateTime.now());
        try {
            ciLinkMapper.insert(link);
        } catch (DuplicateKeyException ignored) {
            // 重复关联视为幂等成功
        }
        return link;
    }

    @Transactional
    public void unlink(Long ciId, String bizType, Long bizId) {
        ciLinkMapper.delete(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getCiId, ciId)
                .eq(CiLink::getBizType, bizType == null ? null : bizType.toUpperCase())
                .eq(CiLink::getBizId, bizId));
    }

    public List<CiItem> listByBiz(String bizType, Long bizId) {
        List<CiLink> links = ciLinkMapper.selectList(new LambdaQueryWrapper<CiLink>()
                .eq(CiLink::getBizType, bizType.toUpperCase()).eq(CiLink::getBizId, bizId));
        if (links.isEmpty()) {
            return List.of();
        }
        return ciItemMapper.selectBatchIds(links.stream().map(CiLink::getCiId).toList());
    }

    // ==================== 内部工具 ====================

    public CiItem require(Long id) {
        CiItem ci = ciItemMapper.selectById(id);
        if (ci == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "配置项不存在");
        }
        return ci;
    }

    private String bizTitle(String bizType, Long bizId) {
        if ("TICKET".equals(bizType)) {
            Ticket t = ticketMapper.selectById(bizId);
            return t == null ? null : t.getTitle();
        }
        if ("CHANGE".equals(bizType)) {
            ChangeRequest c = changeMapper.selectById(bizId);
            return c == null ? null : c.getTitle();
        }
        return null;
    }
}
