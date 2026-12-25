package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.ai.AgentClient;
import com.itops.ticket.approval.ApprovalService;
import com.itops.ticket.ai.ClassifyProducer;
import com.itops.ticket.ai.ClassifyResult;
import com.itops.ticket.automation.AutomationService;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.catalog.ServiceCatalogService;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.AttachmentVO;
import com.itops.ticket.dto.OperationLogVO;
import com.itops.ticket.dto.RateRequest;
import com.itops.ticket.dto.TicketActionRequest;
import com.itops.ticket.dto.TicketCreateRequest;
import com.itops.ticket.dto.TicketDetailVO;
import com.itops.ticket.dto.TicketQuery;
import com.itops.ticket.dto.TicketRelationDtos;
import com.itops.ticket.dto.TicketStatusRequest;
import com.itops.ticket.dto.TicketUpdateRequest;
import com.itops.ticket.dto.TicketVO;
import com.itops.ticket.dto.TransferRequest;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketAttachment;
import com.itops.ticket.entity.TicketComment;
import com.itops.ticket.entity.TicketOperationLog;
import com.itops.ticket.entity.TicketRelation;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.enums.TicketOperation;
import com.itops.ticket.enums.TicketPriority;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.grab.GrabStore;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.KbDocumentMapper;
import com.itops.ticket.mapper.TicketAttachmentMapper;
import com.itops.ticket.mapper.TicketCommentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.TicketOperationLogMapper;
import com.itops.ticket.mapper.TicketRelationMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.oncall.AutoAssignService;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 工单核心服务（v2 状态机）：
 * 0 待处理 →(指派/抢单)→ 1 处理中 →(提交解决)→ 2 待验收 →(验收通过)→ 3 已解决 →(关闭)→ 4 已关闭
 * 2 可驳回回 1；3/4 七天内可重开回 1；0 可取消为 4。
 * 所有流转写处理记录 + 通知 + 审计，并删除详情缓存 / 抢单状态缓存。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketService {

    private static final String SLA_NAME_NORMAL = "正常";
    private static final String SLA_NAME_WARN = "预警";
    private static final String SLA_NAME_BREACH = "超时";
    private static final int REOPEN_DAYS = 7;

    private final TicketMapper ticketMapper;
    private final TicketOperationLogMapper logMapper;
    private final UserMapper userMapper;
    private final TicketAttachmentMapper attachmentMapper;
    private final DepartmentMapper departmentMapper;
    private final TicketCache ticketCache;
    private final GrabStore grabStore;
    private final AgentClient agentClient;
    private final SlaService slaService;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final StatsService statsService;
    private final ServiceCatalogService serviceCatalogService;
    private final AutoAssignService autoAssignService;
    private final TicketRelationMapper ticketRelationMapper;
    private final TicketCommentMapper ticketCommentMapper;
    private final KbDocumentMapper kbDocumentMapper;
    /** 测试环境 app.rocketmq.enabled=false 时该 Bean 不存在，用 ObjectProvider 容错 */
    private final ObjectProvider<ClassifyProducer> classifyProducerProvider;
    /** 用 ObjectProvider 延迟解析，避免 AutomationService → TicketService 形成构造期循环依赖 */
    private final ObjectProvider<AutomationService> automationServiceProvider;
    /** 服务目录绑定审批模板时，建单后发起 SERVICE_REQUEST 审批 */
    private final ApprovalService approvalService;

    // ==================== 建单 ====================

    @Transactional
    public TicketDetailVO create(TicketCreateRequest request, LoginUser operator) {
        LocalDateTime now = LocalDateTime.now();
        Ticket ticket = new Ticket();
        if (request.getCatalogId() != null) {
            // 服务目录提单：按 formSchema 校验动态表单，并填充标题/优先级/处理组
            serviceCatalogService.applyCatalog(ticket, request, operator);
        } else {
            // DTO 已放宽注解以兼容目录提单，普通提单在此补齐必填校验，保证两条路径都受控
            if (!StringUtils.hasText(request.getTitle())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "标题不能为空");
            }
            if (!StringUtils.hasText(request.getDescription())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "问题描述不能为空");
            }
            if (request.getPriority() == null) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "优先级不能为空");
            }
            ticket.setTitle(request.getTitle().trim());
            ticket.setDescription(request.getDescription().trim());
            ticket.setPriority(request.getPriority());
            ticket.setGroupId(request.getGroupId());
        }
        if (ticket.getGroupId() != null) {
            requireDept(ticket.getGroupId());
        }
        ticket.setStatus(TicketStatus.PENDING.getCode());
        ticket.setCreatorId(operator.getId());
        ticket.setReopenCount(0);
        ticket.setApprovalStatus(0);
        ticket.setSource(StringUtils.hasText(request.getSource()) ? request.getSource().trim().toUpperCase() : "WEB");
        ticket.setCreateTime(now);
        ticket.setUpdateTime(now);
        // 建单即按优先级套用 SLA 策略，计算解决截止时间
        slaService.applyPolicy(ticket);
        ticketMapper.insert(ticket);

        addLog(ticket.getId(), operator.getId(), TicketOperation.CREATE, "创建工单");
        // 服务目录绑定审批模板时：建单后立即发起审批，审批中的工单不进入抢单池、不可指派/关闭
        Long approvalTemplateId = ticket.getCatalogId() == null ? null
                : serviceCatalogService.approvalTemplateIdOf(ticket.getCatalogId());
        if (approvalTemplateId != null) {
            var instance = approvalService.start("SERVICE_REQUEST", ticket.getId(), approvalTemplateId,
                    "服务申请审批：" + ticket.getTitle(), operator.getId());
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                    .eq(Ticket::getId, ticket.getId())
                    .set(Ticket::getApprovalStatus, 1)
                    .set(Ticket::getApprovalInstanceId, instance.getId()));
            addLog(ticket.getId(), operator.getId(), TicketOperation.SUBMIT_APPROVAL, "提交服务申请审批");
        }
        // 新工单加入布隆过滤器，避免详情接口把刚创建的工单误判为不存在
        ticketCache.addToBloom(ticket.getId());
        // 初始化抢单状态缓存 ticket:status:{id}（Hash：status / handlerId），供抢单判断与预占使用
        grabStore.initStatus(ticket.getId(), TicketStatus.PENDING.getCode(), null);
        // 事务提交后再发 MQ，避免消费者查不到尚未提交的工单
        publishClassifyAfterCommit(ticket.getId());
        slaService.scheduleAfterCommit(ticket.getId());
        auditService.record("TICKET_CREATE", "TICKET", String.valueOf(ticket.getId()), "创建工单：" + ticket.getTitle());
        // MQ 未启用（测试/单机同步模式）时不会异步回写分类，建单后直接触发 TICKET_CREATED 规则；
        // MQ 启用时由 applyClassifyResult 在分类回写后触发，保证规则能匹配 category
        if (classifyProducerProvider.getIfAvailable() == null) {
            fireAutomation(AutomationService.EVENT_CREATED, ticket.getId());
        }
        statsService.evict();
        return detailInternal(ticket.getId());
    }

    /** 手动触发/重试 AI 分类：同步调 Agent 并回写类别、置信度、摘要与建议处理组 */
    public TicketDetailVO classify(Long id, LoginUser operator) {
        requireVisibleTicket(id, operator);
        Ticket ticket = requireTicket(id);
        ClassifyResult result = agentClient.classify(ticket.getTitle(), ticket.getDescription());
        applyClassifyResult(id, result);
        return detailInternal(id);
    }

    /** 回写 AI 分类结果（手动分类与 MQ 异步分类共用） */
    public void applyClassifyResult(Long id, ClassifyResult result) {
        String category = result.category() == null || result.category().isBlank() ? "其他" : result.category();
        Long suggestedGroup = resolveSuggestedGroup(category);
        ticketMapper.updateClassify(id, category, result.confidence(), result.summary(), suggestedGroup);
        evictTicket(id);
        fireAutomation(AutomationService.EVENT_CREATED, id);
    }

    /** 按 AI 类别映射建议处理组（按名称匹配，组被改名/删除时返回 null 不影响主流程） */
    private Long resolveSuggestedGroup(String category) {
        String deptName = switch (category) {
            case "网络/VPN" -> "网络运维组";
            case "硬件设备", "软件应用", "邮箱/OA" -> "终端支持组";
            default -> "服务台";
        };
        Department dept = departmentMapper.selectOne(new LambdaQueryWrapper<Department>()
                .eq(Department::getName, deptName).last("LIMIT 1"));
        return dept == null ? null : dept.getId();
    }

    private void publishClassifyAfterCommit(Long ticketId) {
        ClassifyProducer producer = classifyProducerProvider.getIfAvailable();
        if (producer == null) {
            return;
        }
        Runnable send = () -> {
            try {
                producer.send(ticketId);
                log.info("已发送工单分类消息: ticketId={}", ticketId);
            } catch (Exception e) {
                // 分类是异步增强，发送失败不能影响建单成功；可调 /api/tickets/{id}/classify 手动重试
                log.warn("工单分类消息发送失败（不影响建单）: ticketId={}", ticketId, e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    // ==================== 查询（数据权限） ====================

    public PageResult<TicketVO> page(TicketQuery query, LoginUser operator) {
        if (query.getStatus() != null && TicketStatus.fromCode(query.getStatus()) == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "status 取值 0~4");
        }
        if (query.getPriority() != null && TicketPriority.fromCode(query.getPriority()) == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "priority 取值 0~3");
        }
        if (query.getSlaStatus() != null && (query.getSlaStatus() < 0 || query.getSlaStatus() > 2)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "slaStatus 取值 0~2");
        }

        String scope = resolveScope(query.getScope(), operator);
        String keyword = StringUtils.hasText(query.getKeyword()) ? query.getKeyword().trim() : null;
        LambdaQueryWrapper<Ticket> wrapper = new LambdaQueryWrapper<>();
        applyScope(wrapper, scope, operator);

        if (!"pool".equals(scope)) {
            wrapper.eq(query.getStatus() != null, Ticket::getStatus, query.getStatus());
        }
        wrapper.eq(query.getPriority() != null, Ticket::getPriority, query.getPriority())
                .eq(StringUtils.hasText(query.getCategory()), Ticket::getCategory, query.getCategory())
                .eq(query.getGroupId() != null, Ticket::getGroupId, query.getGroupId())
                .eq(query.getHandlerId() != null, Ticket::getHandlerId, query.getHandlerId())
                .eq(query.getSlaStatus() != null, Ticket::getSlaStatus, query.getSlaStatus())
                // 前缀匹配才能走索引；like '%x%' 会全表扫描
                .likeRight(keyword != null, Ticket::getTitle, keyword);

        if ("pool".equals(scope)) {
            // 抢单池：高优先级优先，同优先级先到先得
            wrapper.orderByDesc(Ticket::getPriority).orderByAsc(Ticket::getCreateTime).orderByAsc(Ticket::getId);
        } else {
            wrapper.orderByDesc(Ticket::getCreateTime).orderByDesc(Ticket::getId);
        }

        Page<Ticket> page = ticketMapper.selectPage(new Page<>(query.getPage(), query.getSize()), wrapper);
        return new PageResult<>(toVOList(page.getRecords()), page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /** 抢单池：待处理 + 本组（或未分组）工单，仅工程师可见 */
    public PageResult<TicketVO> pool(TicketQuery query, LoginUser operator) {
        if (!operator.isEngineer() || !operator.hasPerm("ticket:grab")) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有工程师可以查看抢单池");
        }
        query.setScope("pool");
        return page(query, operator);
    }

    private String resolveScope(String requested, LoginUser operator) {
        String scope = StringUtils.hasText(requested) ? requested.trim().toLowerCase() : null;
        if (scope == null) {
            if (operator.isManager() || operator.hasPerm("ticket:view:all")) {
                return "all";
            }
            return operator.hasPerm("ticket:view:group") ? "group" : "mine";
        }
        switch (scope) {
            case "all" -> {
                if (!operator.isManager() && !operator.hasPerm("ticket:view:all")) {
                    throw new BusinessException(ResultCode.FORBIDDEN, "无权查看全部工单");
                }
                return "all";
            }
            case "group" -> {
                if (!operator.isManager() && !operator.hasPerm("ticket:view:group")) {
                    throw new BusinessException(ResultCode.FORBIDDEN, "无权查看本组工单");
                }
                return "group";
            }
            case "pool" -> {
                if (!operator.hasPerm("ticket:grab")) {
                    throw new BusinessException(ResultCode.FORBIDDEN, "只有工程师可以查看抢单池");
                }
                return "pool";
            }
            case "mine" -> {
                return "mine";
            }
            default -> throw new BusinessException(ResultCode.BAD_REQUEST, "scope 取值 mine/group/all/pool");
        }
    }

    private void applyScope(LambdaQueryWrapper<Ticket> wrapper, String scope, LoginUser operator) {
        Long me = operator.getId();
        Long dept = operator.getDeptId();
        switch (scope) {
            case "all" -> {
                // 管理员/主管/全局数据权限：不加限制
            }
            case "group" -> wrapper.and(q -> {
                q.eq(Ticket::getCreatorId, me).or().eq(Ticket::getHandlerId, me);
                if (dept != null) {
                    q.or().eq(Ticket::getGroupId, dept);
                }
            });
            case "mine" -> wrapper.and(q -> q.eq(Ticket::getCreatorId, me).or().eq(Ticket::getHandlerId, me));
            case "pool" -> {
                wrapper.eq(Ticket::getStatus, TicketStatus.PENDING.getCode())
                        // 服务申请审批中的工单不进入抢单池
                        .ne(Ticket::getApprovalStatus, 1);
                if (dept != null) {
                    wrapper.and(q -> q.eq(Ticket::getGroupId, dept).or().isNull(Ticket::getGroupId));
                }
            }
            default -> {
            }
        }
    }

    /** 数据权限校验：本人相关 / 本组（有 group 权限）/ 全局（管理员、主管或 view:all） */
    public void assertCanView(TicketVO vo, LoginUser operator) {
        if (operator.isManager() || operator.hasPerm("ticket:view:all")) {
            return;
        }
        if (operator.getId().equals(vo.getCreatorId()) || operator.getId().equals(vo.getHandlerId())) {
            return;
        }
        if (operator.hasPerm("ticket:view:group") && operator.getDeptId() != null
                && operator.getDeptId().equals(vo.getGroupId())) {
            return;
        }
        throw new BusinessException(ResultCode.FORBIDDEN, "无权查看该工单");
    }

    public Ticket requireVisibleTicket(Long id, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertCanView(toVO(ticket), operator);
        return ticket;
    }

    // ==================== 详情（Cache Aside） ====================

    /** 内部详情：不做数据权限校验，仅限服务内部/已鉴权的调用方使用 */
    public TicketDetailVO detailInternal(Long id) {
        if (!ticketCache.mightExist(id)) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
        }
        String raw = ticketCache.getRaw(id);
        if (raw != null) {
            TicketDetailVO cached = ticketCache.decode(raw);
            if (cached != null) {
                return cached;
            }
        }
        return ticketCache.rebuildWithLock(id, () -> {
            // 双重检查：拿到锁时可能已被其他线程重建完成，直接复用，避免重复打 DB
            String again = ticketCache.getRaw(id);
            if (again != null) {
                TicketDetailVO cached = ticketCache.decode(again);
                if (cached != null) {
                    return cached;
                }
            }
            Ticket ticket = ticketMapper.selectById(id);
            if (ticket == null) {
                // 空值缓存（短 TTL）：防止同一个不存在的 id 反复穿透到 DB
                ticketCache.putNull(id);
                throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
            }
            TicketDetailVO vo = buildDetail(ticket);
            ticketCache.put(id, vo);
            return vo;
        });
    }

    public TicketDetailVO detail(Long id, LoginUser operator) {
        TicketDetailVO vo = detailInternal(id);
        assertCanView(vo, operator);
        return vo;
    }

    /** 从 DB 组装详情（处理记录 + 附件 + 用户名 + 处理组名），只在缓存未命中时调用 */
    private TicketDetailVO buildDetail(Ticket ticket) {
        Long id = ticket.getId();
        List<TicketOperationLog> logs = logMapper.selectList(new LambdaQueryWrapper<TicketOperationLog>()
                .eq(TicketOperationLog::getTicketId, id)
                .orderByAsc(TicketOperationLog::getCreateTime)
                .orderByAsc(TicketOperationLog::getId));
        List<TicketAttachment> attachments = attachmentMapper.selectList(new LambdaQueryWrapper<TicketAttachment>()
                .eq(TicketAttachment::getTicketId, id)
                .orderByAsc(TicketAttachment::getId));

        Set<Long> userIds = new HashSet<>();
        userIds.add(ticket.getCreatorId());
        userIds.add(ticket.getHandlerId());
        logs.forEach(op -> userIds.add(op.getOperatorId()));
        Map<Long, String> usernames = loadUsernames(userIds);

        TicketDetailVO vo = new TicketDetailVO();
        fill(vo, ticket, usernames, loadGroupNames(ticket.getGroupId()));
        vo.setCatalogName(serviceCatalogService.nameOf(ticket.getCatalogId()));
        vo.setLogs(logs.stream().map(op -> {
            OperationLogVO logVO = new OperationLogVO();
            logVO.setId(op.getId());
            logVO.setOperatorId(op.getOperatorId());
            logVO.setOperatorName(op.getOperatorId() != null && op.getOperatorId() == 0L
                    ? "系统" : usernames.get(op.getOperatorId()));
            logVO.setOperation(op.getOperation());
            logVO.setOperationName(TicketOperation.labelOf(op.getOperation()));
            logVO.setRemark(op.getRemark());
            logVO.setCreateTime(op.getCreateTime());
            return logVO;
        }).toList());
        vo.setAttachments(attachments.stream()
                .map(a -> new AttachmentVO(a.getId(), a.getTicketId(), a.getFileName(), a.getCreateTime()))
                .toList());
        return vo;
    }

    /** 启动预热：把「待处理 + 高优先级」的热点工单详情提前写入缓存，减少冷启动后的回源尖峰 */
    public int warmUpHotTickets(int limit) {
        List<Ticket> hotTickets = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getStatus, TicketStatus.PENDING.getCode())
                .orderByDesc(Ticket::getPriority)
                .orderByDesc(Ticket::getCreateTime)
                .last("LIMIT " + limit));
        int warmed = 0;
        for (Ticket ticket : hotTickets) {
            try {
                detailInternal(ticket.getId());
                warmed++;
            } catch (Exception e) {
                log.warn("预热工单缓存失败: ticketId={}, reason={}", ticket.getId(), e.getMessage());
            }
        }
        return warmed;
    }

    // ==================== 编辑 ====================

    @Transactional
    public TicketVO update(Long id, TicketUpdateRequest request, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有创建人或管理员可以修改工单");
        }
        if (!Integer.valueOf(TicketStatus.PENDING.getCode()).equals(ticket.getStatus())) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "只有待处理工单可以修改");
        }

        // 带 status=0 条件更新，避免与并发抢单/指派交错修改已进入处理中的工单
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, TicketStatus.PENDING.getCode())
                .set(Ticket::getTitle, request.getTitle().trim())
                .set(Ticket::getDescription, request.getDescription().trim())
                .set(Ticket::getPriority, request.getPriority())
                .set(Ticket::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        evictTicket(id);
        statsService.evict();
        return toVO(requireTicket(id));
    }

    // ==================== 状态流转动作 ====================

    /** 指派：指派到人（0→1）或指派到组（保持待处理，组内工程师可抢） */
    @Transactional
    public TicketDetailVO assign(Long id, Long handlerId, Long groupId, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        assertNotInApproval(ticket);
        int current = ticket.getStatus();
        if (current != TicketStatus.PENDING.getCode() && current != TicketStatus.PROCESSING.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "当前状态「" + TicketStatus.descOf(current) + "」不可指派");
        }
        if (handlerId == null && groupId == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择处理人或处理组");
        }
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, current)
                .set(Ticket::getUpdateTime, now);
        String defaultRemark;
        Long notifyUser = null;

        if (handlerId != null) {
            User handler = requireEngineer(handlerId);
            Long finalGroup = groupId != null ? requireDept(groupId).getId() : handler.getDeptId();
            update.set(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                    .set(Ticket::getHandlerId, handlerId)
                    .set(Ticket::getGroupId, finalGroup)
                    .setSql("first_response_time = COALESCE(first_response_time, NOW())");
            defaultRemark = "指派给 " + handler.getUsername();
            notifyUser = handlerId;
        } else {
            Department dept = requireDept(groupId);
            update.set(Ticket::getGroupId, dept.getId());
            defaultRemark = "指派到处理组「" + dept.getName() + "」";
            notifyUser = dept.getLeaderId();
        }
        int rows = ticketMapper.update(null, update);
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : defaultRemark;
        addLog(id, operator.getId(), TicketOperation.ASSIGN, text);
        if (notifyUser != null && !notifyUser.equals(operator.getId())) {
            notify(notifyUser, "ASSIGN", "工单已指派给你", "工单 #" + id + "「" + ticket.getTitle() + "」" + defaultRemark, id);
        }
        if (!operator.getId().equals(ticket.getCreatorId())) {
            notify(ticket.getCreatorId(), "ASSIGN", "工单已受理", "工单 #" + id + " " + defaultRemark, id);
        }
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_ASSIGN", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 转派：转给其他工程师或处理组 */
    @Transactional
    public TicketDetailVO transfer(Long id, TransferRequest request, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        assertNotInApproval(ticket);
        int current = ticket.getStatus();
        if (current != TicketStatus.PENDING.getCode() && current != TicketStatus.PROCESSING.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "当前状态「" + TicketStatus.descOf(current) + "」不可转派");
        }
        if (request.getHandlerId() == null && request.getGroupId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择转派对象");
        }
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<Ticket> update = new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, current)
                .set(Ticket::getUpdateTime, now);
        String defaultRemark;
        Long notifyUser = null;
        if (request.getHandlerId() != null) {
            User handler = requireEngineer(request.getHandlerId());
            Long finalGroup = request.getGroupId() != null ? requireDept(request.getGroupId()).getId() : handler.getDeptId();
            update.set(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                    .set(Ticket::getHandlerId, request.getHandlerId())
                    .set(Ticket::getGroupId, finalGroup)
                    .setSql("first_response_time = COALESCE(first_response_time, NOW())");
            defaultRemark = "转派给 " + handler.getUsername();
            notifyUser = request.getHandlerId();
        } else {
            Department dept = requireDept(request.getGroupId());
            update.set(Ticket::getGroupId, dept.getId());
            defaultRemark = "转派到处理组「" + dept.getName() + "」";
            notifyUser = dept.getLeaderId();
        }
        int rows = ticketMapper.update(null, update);
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(request.getRemark()) ? request.getRemark().trim() : defaultRemark;
        addLog(id, operator.getId(), TicketOperation.TRANSFER, text);
        if (notifyUser != null && !notifyUser.equals(operator.getId())) {
            notify(notifyUser, "ASSIGN", "工单已转派给你", "工单 #" + id + "「" + ticket.getTitle() + "」" + defaultRemark, id);
        }
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_TRANSFER", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 提交解决（1→2 待验收）：处理人或管理员 */
    @Transactional
    public TicketDetailVO resolve(Long id, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        if (ticket.getStatus() != TicketStatus.PROCESSING.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "只有处理中的工单可以提交解决，当前为「" + TicketStatus.descOf(ticket.getStatus()) + "」");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getHandlerId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有处理人或管理员可以提交解决");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                .set(Ticket::getStatus, TicketStatus.WAITING_ACCEPT.getCode())
                .set(Ticket::getResolvedTime, now)
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : "问题已解决，请验收";
        addLog(id, operator.getId(), TicketOperation.RESOLVE, text);
        notify(ticket.getCreatorId(), "RESOLVE", "工单待验收", "工单 #" + id + "「" + ticket.getTitle() + "」已处理完成，请验收", id);
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_RESOLVE", "TICKET", String.valueOf(id), text);
        fireAutomation(AutomationService.EVENT_RESOLVED, id);
        // 已解决工单写入向量库（供相似工单检索），外部调用放在事务提交后且失败不影响主流程
        indexSolvedTicketAfterCommit(id);
        // 同时自动沉淀为待审核知识草稿：审核通过后才进入知识问答库，防止未审核经验污染知识库
        autoDraftKbAfterCommit(id);
        return detailInternal(id);
    }

    private void indexSolvedTicketAfterCommit(Long ticketId) {
        Runnable task = () -> {
            try {
                Ticket ticket = ticketMapper.selectById(ticketId);
                if (ticket == null) {
                    return;
                }
                String content = "标题：" + ticket.getTitle() + "\n描述：" + ticket.getDescription()
                        + (StringUtils.hasText(ticket.getCategory()) ? "\n分类：" + ticket.getCategory() : "");
                agentClient.indexTicket(ticketId, ticket.getTitle(), content);
            } catch (Exception e) {
                log.warn("已解决工单写入向量库失败（不影响主流程）: ticketId={}, reason={}", ticketId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /** 验收通过（2→3 已解决）：报单人或管理员 */
    @Transactional
    public TicketDetailVO accept(Long id, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        if (ticket.getStatus() != TicketStatus.WAITING_ACCEPT.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "只有待验收工单可以验收，当前为「" + TicketStatus.descOf(ticket.getStatus()) + "」");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有报单人或管理员可以验收");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, TicketStatus.WAITING_ACCEPT.getCode())
                .set(Ticket::getStatus, TicketStatus.RESOLVED.getCode())
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : "验收通过";
        addLog(id, operator.getId(), TicketOperation.ACCEPT, text);
        notify(ticket.getHandlerId(), "ACCEPT", "工单验收通过", "工单 #" + id + "「" + ticket.getTitle() + "」已验收通过", id);
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_ACCEPT", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 验收驳回（2→1 处理中，重开次数 +1）：报单人或管理员 */
    @Transactional
    public TicketDetailVO reject(Long id, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        if (ticket.getStatus() != TicketStatus.WAITING_ACCEPT.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "只有待验收工单可以驳回，当前为「" + TicketStatus.descOf(ticket.getStatus()) + "」");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有报单人或管理员可以驳回验收");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, TicketStatus.WAITING_ACCEPT.getCode())
                .set(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                .set(Ticket::getResolvedTime, null)
                .setSql("reopen_count = reopen_count + 1")
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : "验收驳回，问题仍未解决";
        addLog(id, operator.getId(), TicketOperation.REJECT, text);
        notify(ticket.getHandlerId(), "REJECT", "工单验收被驳回", "工单 #" + id + "「" + ticket.getTitle() + "」被驳回：" + text, id);
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_REJECT", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 关闭（3→4 已关闭）或取消（0→4）：报单人或管理员 */
    @Transactional
    public TicketDetailVO close(Long id, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        assertNotInApproval(ticket);
        int current = ticket.getStatus();
        boolean cancel = current == TicketStatus.PENDING.getCode();
        if (!cancel && current != TicketStatus.RESOLVED.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "只有已解决或待处理工单可以关闭/取消，当前为「" + TicketStatus.descOf(current) + "」");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有报单人或管理员可以关闭工单");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, current)
                .set(Ticket::getStatus, TicketStatus.CLOSED.getCode())
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : (cancel ? "报单人取消工单" : "工单已关闭");
        addLog(id, operator.getId(), cancel ? TicketOperation.CANCEL : TicketOperation.CLOSE, text);
        if (ticket.getHandlerId() != null && !ticket.getHandlerId().equals(operator.getId())) {
            notify(ticket.getHandlerId(), "CLOSE", cancel ? "工单已取消" : "工单已关闭",
                    "工单 #" + id + "「" + ticket.getTitle() + "」" + text, id);
        }
        evictTicket(id);
        statsService.evict();
        auditService.record(cancel ? "TICKET_CANCEL" : "TICKET_CLOSE", "TICKET", String.valueOf(id), text);
        if (!cancel) {
            fireAutomation(AutomationService.EVENT_CLOSED, id);
        }
        return detailInternal(id);
    }

    /**
     * 告警恢复自动关单：监控告警对应的工单不经过人工验收直接关闭（0/1/2/3 → 4）。
     * 与人工 close 分开：人工 close 只允许待处理或已解决，自动关单允许任意未关闭状态，但同样写操作记录/通知/审计/自动化事件。
     */
    @Transactional
    public boolean autoCloseByAlert(Long id, String reason, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        if (ticket.getMergeIntoId() != null) {
            return false;
        }
        int current = ticket.getStatus();
        if (current == TicketStatus.CLOSED.getCode()) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .in(Ticket::getStatus, TicketStatus.PENDING.getCode(), TicketStatus.PROCESSING.getCode(),
                        TicketStatus.WAITING_ACCEPT.getCode(), TicketStatus.RESOLVED.getCode())
                .set(Ticket::getStatus, TicketStatus.CLOSED.getCode())
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            return false;
        }
        addLog(id, operator.getId(), TicketOperation.CLOSE, reason);
        if (ticket.getHandlerId() != null && !ticket.getHandlerId().equals(operator.getId())) {
            notify(ticket.getHandlerId(), "CLOSE", "告警已恢复，工单自动关闭",
                    "工单 #" + id + "「" + ticket.getTitle() + "」" + reason, id);
        }
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_AUTO_CLOSE", "TICKET", String.valueOf(id), reason);
        fireAutomation(AutomationService.EVENT_CLOSED, id);
        return true;
    }

    /** 重开（3/4→1 处理中，7 天内可申请，重开次数 +1）：报单人或管理员 */
    @Transactional
    public TicketDetailVO reopen(Long id, String remark, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        int current = ticket.getStatus();
        if (current != TicketStatus.RESOLVED.getCode() && current != TicketStatus.CLOSED.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "只有已解决或已关闭工单可以重开，当前为「" + TicketStatus.descOf(current) + "」");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有报单人或管理员可以重开工单");
        }
        LocalDateTime base = ticket.getResolvedTime() != null ? ticket.getResolvedTime() : ticket.getUpdateTime();
        if (base != null && LocalDateTime.now().isAfter(base.plusDays(REOPEN_DAYS))) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "已超过 " + REOPEN_DAYS + " 天重开期限，请新建工单");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .eq(Ticket::getStatus, current)
                .set(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                .set(Ticket::getResolvedTime, null)
                .set(Ticket::getSlaStatus, 0)
                .setSql("reopen_count = reopen_count + 1")
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String text = StringUtils.hasText(remark) ? remark.trim() : "问题复现，申请重开";
        addLog(id, operator.getId(), TicketOperation.REOPEN, text);
        notify(ticket.getHandlerId(), "REOPEN", "工单被重开", "工单 #" + id + "「" + ticket.getTitle() + "」被重开：" + text, id);
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_REOPEN", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 满意度评价（已解决/已关闭）：报单人或管理员 */
    @Transactional
    public TicketDetailVO rate(Long id, RateRequest request, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        int current = ticket.getStatus();
        if (current != TicketStatus.RESOLVED.getCode() && current != TicketStatus.CLOSED.getCode()) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单解决后才能评价");
        }
        if (!operator.isManager() && !operator.getId().equals(ticket.getCreatorId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有报单人可以评价");
        }
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .in(Ticket::getStatus, TicketStatus.RESOLVED.getCode(), TicketStatus.CLOSED.getCode())
                .set(Ticket::getSatisfaction, request.getSatisfaction())
                .set(Ticket::getSatisfactionTags, request.getTags())
                .set(Ticket::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        addLog(id, operator.getId(), TicketOperation.RATE, "满意度 " + request.getSatisfaction() + " 星"
                + (StringUtils.hasText(request.getTags()) ? "：" + request.getTags() : ""));
        notify(ticket.getHandlerId(), "RATE", "收到工单评价",
                "工单 #" + id + " 获得 " + request.getSatisfaction() + " 星评价", id);
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_RATE", "TICKET", String.valueOf(id), "satisfaction=" + request.getSatisfaction());
        return detailInternal(id);
    }

    /** 兼容旧版通用状态接口：按目标状态路由到具体动作 */
    @Transactional
    public TicketDetailVO changeStatus(Long id, TicketStatusRequest request, LoginUser operator) {
        int target = request.getTargetStatus();
        return switch (target) {
            case 1 -> assign(id, request.getHandlerId(), request.getGroupId(), request.getRemark(), operator);
            case 2 -> resolve(id, request.getRemark(), operator);
            case 3 -> accept(id, request.getRemark(), operator);
            case 4 -> close(id, request.getRemark(), operator);
            default -> throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "不支持的目标状态: " + target);
        };
    }

    // ==================== 智能派单（v3.1-H） ====================

    /** 手动触发智能派单：选人交给 AutoAssignService，落库/通知复用 assign 链路 */
    @Transactional
    public Map<String, Object> autoAssign(Long id, LoginUser operator) {
        Ticket ticket = requireTicket(id);
        assertNotMerged(ticket);
        AutoAssignService.Pick pick = autoAssignService.pick(ticket);
        assign(id, pick.userId(), null, "智能派单：" + pick.reason(), operator);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("handlerId", pick.userId());
        result.put("handlerName", pick.username());
        result.put("reason", pick.reason());
        return result;
    }

    // ==================== 关联、子任务与合并（v3.1-I） ====================

    /** 工单详情用：双向关联 + 子任务进度 + 被合并信息 */
    public Map<String, Object> relations(Long id, LoginUser operator) {
        Ticket ticket = requireVisibleTicket(id, operator);
        List<TicketRelation> outgoing = ticketRelationMapper.selectList(new LambdaQueryWrapper<TicketRelation>()
                .eq(TicketRelation::getTicketId, id).orderByAsc(TicketRelation::getId));
        List<TicketRelation> incoming = ticketRelationMapper.selectList(new LambdaQueryWrapper<TicketRelation>()
                .eq(TicketRelation::getRelatedTicketId, id).orderByAsc(TicketRelation::getId));
        Set<Long> relatedIds = new HashSet<>();
        outgoing.forEach(r -> relatedIds.add(r.getRelatedTicketId()));
        incoming.forEach(r -> relatedIds.add(r.getTicketId()));
        relatedIds.remove(null);
        Map<Long, Ticket> relatedTickets = relatedIds.isEmpty() ? Map.of()
                : ticketMapper.selectByIds(relatedIds).stream().collect(Collectors.toMap(Ticket::getId, t -> t));
        List<Map<String, Object>> relationVos = new ArrayList<>();
        for (TicketRelation r : outgoing) {
            relationVos.add(relationVo(r, "OUT", relatedTickets.get(r.getRelatedTicketId())));
        }
        for (TicketRelation r : incoming) {
            relationVos.add(relationVo(r, "IN", relatedTickets.get(r.getTicketId())));
        }
        List<Ticket> children = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .eq(Ticket::getParentId, id).orderByAsc(Ticket::getId));
        Map<Long, String> userNames = loadUsernames(children.stream().map(Ticket::getHandlerId).toList());
        List<Map<String, Object>> childVos = children.stream().map(c -> {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("id", c.getId());
            vo.put("title", c.getTitle());
            vo.put("status", c.getStatus());
            vo.put("statusName", TicketStatus.descOf(c.getStatus()));
            vo.put("priority", c.getPriority());
            vo.put("handlerId", c.getHandlerId());
            vo.put("handlerName", c.getHandlerId() == null ? null : userNames.get(c.getHandlerId()));
            return vo;
        }).toList();
        long done = children.stream().filter(c -> c.getStatus() != null
                && (c.getStatus() == TicketStatus.RESOLVED.getCode() || c.getStatus() == TicketStatus.CLOSED.getCode())).count();
        List<Map<String, Object>> mergedFrom = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                        .eq(Ticket::getMergeIntoId, id).orderByAsc(Ticket::getId)).stream()
                .map(m -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", m.getId());
                    item.put("title", m.getTitle());
                    item.put("status", m.getStatus());
                    return item;
                }).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ticketId", id);
        result.put("relations", relationVos);
        result.put("children", childVos);
        result.put("childrenTotal", children.size());
        result.put("childrenDone", done);
        result.put("mergedIntoId", ticket.getMergeIntoId());
        if (ticket.getMergeIntoId() != null) {
            Ticket target = ticketMapper.selectById(ticket.getMergeIntoId());
            if (target != null) {
                Map<String, Object> mergedInto = new LinkedHashMap<>();
                mergedInto.put("id", target.getId());
                mergedInto.put("title", target.getTitle());
                mergedInto.put("status", target.getStatus());
                mergedInto.put("statusName", TicketStatus.descOf(target.getStatus()));
                result.put("mergedInto", mergedInto);
            }
        }
        result.put("mergedFrom", mergedFrom);
        return result;
    }

    @Transactional
    public Map<String, Object> addRelation(Long id, TicketRelationDtos.RelationRequest req, LoginUser operator) {
        if (req == null || req.relatedTicketId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "relatedTicketId 不能为空");
        }
        int type = req.relationType() == null ? 0 : req.relationType();
        if (type < 0 || type > 2) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "关联类型取值 0~2");
        }
        requireVisibleTicket(id, operator);
        if (id.equals(req.relatedTicketId())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能关联工单自身");
        }
        Ticket target = requireTicket(req.relatedTicketId());
        assertCanView(toVO(target), operator);
        Long exists = ticketRelationMapper.selectCount(new LambdaQueryWrapper<TicketRelation>()
                .eq(TicketRelation::getTicketId, id)
                .eq(TicketRelation::getRelatedTicketId, req.relatedTicketId())
                .eq(TicketRelation::getRelationType, type));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "已存在相同的关联关系");
        }
        TicketRelation relation = new TicketRelation();
        relation.setTicketId(id);
        relation.setRelatedTicketId(req.relatedTicketId());
        relation.setRelationType(type);
        relation.setCreateTime(LocalDateTime.now());
        ticketRelationMapper.insert(relation);
        addLog(id, operator.getId(), TicketOperation.LINK,
                "关联工单 #" + req.relatedTicketId() + "（" + relationTypeName(type) + "）");
        evictTicket(id);
        auditService.record("TICKET_LINK", "TICKET", String.valueOf(id), "关联工单 #" + req.relatedTicketId());
        return relationVo(relation, "OUT", target);
    }

    @Transactional
    public void removeRelation(Long relationId, LoginUser operator) {
        TicketRelation relation = ticketRelationMapper.selectById(relationId);
        if (relation == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "关联关系不存在");
        }
        requireVisibleTicket(relation.getTicketId(), operator);
        ticketRelationMapper.deleteById(relationId);
        addLog(relation.getTicketId(), operator.getId(), TicketOperation.UNLINK, "取消关联工单 #" + relation.getRelatedTicketId());
        evictTicket(relation.getTicketId());
        evictTicket(relation.getRelatedTicketId());
        auditService.record("TICKET_UNLINK", "TICKET", String.valueOf(relation.getTicketId()),
                "取消关联工单 #" + relation.getRelatedTicketId());
    }

    /** 创建子任务：继承父单报单人与处理组，子单正常走工单流程 */
    @Transactional
    public TicketDetailVO createChild(Long id, TicketRelationDtos.ChildRequest req, LoginUser operator) {
        Ticket parent = requireVisibleTicket(id, operator);
        assertNotMerged(parent);
        if (req == null || !StringUtils.hasText(req.title())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "子任务标题不能为空");
        }
        if (!StringUtils.hasText(req.description())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "子任务描述不能为空");
        }
        int priority = req.priority() != null ? req.priority() : (parent.getPriority() == null ? 1 : parent.getPriority());
        if (priority < 0 || priority > 3) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "优先级取值 0~3");
        }
        LocalDateTime now = LocalDateTime.now();
        Ticket child = new Ticket();
        child.setTitle(req.title().trim());
        child.setDescription(req.description().trim());
        child.setPriority(priority);
        child.setStatus(TicketStatus.PENDING.getCode());
        child.setCreatorId(parent.getCreatorId());
        child.setGroupId(parent.getGroupId());
        child.setParentId(id);
        child.setReopenCount(0);
        child.setSource("WEB");
        child.setCreateTime(now);
        child.setUpdateTime(now);
        slaService.applyPolicy(child);
        ticketMapper.insert(child);
        addLog(child.getId(), operator.getId(), TicketOperation.CREATE, "创建子任务（父工单 #" + id + "）");
        addLog(id, operator.getId(), TicketOperation.SUBTASK, "创建子任务 #" + child.getId() + "：" + child.getTitle());
        ticketCache.addToBloom(child.getId());
        grabStore.initStatus(child.getId(), TicketStatus.PENDING.getCode(), null);
        publishClassifyAfterCommit(child.getId());
        slaService.scheduleAfterCommit(child.getId());
        if (req.handlerId() != null) {
            assign(child.getId(), req.handlerId(), null, "子任务指派", operator);
        }
        evictTicket(id);
        statsService.evict();
        auditService.record("TICKET_SUBTASK", "TICKET", String.valueOf(id), "创建子任务 #" + child.getId());
        return detailInternal(child.getId());
    }

    /** 合并重复工单：源单关闭并指向主单，写操作记录与公开评论；合并后源单禁止其它流转 */
    @Transactional
    public TicketDetailVO merge(Long id, TicketRelationDtos.MergeRequest req, LoginUser operator) {
        if (req == null || req.targetTicketId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择主工单");
        }
        if (id.equals(req.targetTicketId())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能将工单合并到自身");
        }
        Ticket source = requireTicket(id);
        assertCanView(toVO(source), operator);
        if (source.getMergeIntoId() != null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "该工单已合并，不能重复合并");
        }
        Ticket target = requireTicket(req.targetTicketId());
        assertCanView(toVO(target), operator);
        if (target.getMergeIntoId() != null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "目标工单已被合并，请选择主工单");
        }
        if (Integer.valueOf(TicketStatus.CLOSED.getCode()).equals(source.getStatus())) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "已关闭工单不能合并");
        }
        LocalDateTime now = LocalDateTime.now();
        int rows = ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .isNull(Ticket::getMergeIntoId)
                .set(Ticket::getStatus, TicketStatus.CLOSED.getCode())
                .set(Ticket::getMergeIntoId, req.targetTicketId())
                .set(Ticket::getUpdateTime, now));
        if (rows == 0) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID, "工单状态已变更，请刷新后重试");
        }
        String extra = StringUtils.hasText(req.remark()) ? "：" + req.remark().trim() : "";
        String text = "合并至工单 #" + req.targetTicketId() + extra;
        addLog(id, operator.getId(), TicketOperation.MERGE, text);
        TicketComment comment = new TicketComment();
        comment.setTicketId(id);
        comment.setUserId(operator.getId());
        comment.setInternal(0);
        comment.setContent("工单已合并至 #" + req.targetTicketId() + "「" + target.getTitle() + "」" + extra);
        comment.setCreateTime(now);
        ticketCommentMapper.insert(comment);
        if (target.getHandlerId() != null && !target.getHandlerId().equals(operator.getId())) {
            notify(target.getHandlerId(), "MERGE", "有重复工单合并到你的工单",
                    "工单 #" + id + " 已合并至工单 #" + target.getId(), target.getId());
        }
        evictTicket(id);
        evictTicket(target.getId());
        statsService.evict();
        auditService.record("TICKET_MERGE", "TICKET", String.valueOf(id), text);
        return detailInternal(id);
    }

    /** 工单沉淀为知识草稿：不直接进向量库，待 kb:review 审核通过后由知识库模块索引 */
    @Transactional
    public KbDocument toKb(Long id, LoginUser operator) {
        Ticket ticket = requireVisibleTicket(id, operator);
        return createKbDraft(ticket, operator.getId());
    }

    /** 组装知识草稿原文：标题/现象/分类/AI 摘要/处理过程留痕 */
    private String buildKbDraftContent(Ticket ticket) {
        Long id = ticket.getId();
        StringBuilder content = new StringBuilder();
        content.append("标题：").append(ticket.getTitle()).append("\n")
                .append("现象描述：").append(ticket.getDescription()).append("\n");
        if (StringUtils.hasText(ticket.getCategory())) {
            content.append("分类：").append(ticket.getCategory()).append("\n");
        }
        if (StringUtils.hasText(ticket.getAiSummary())) {
            content.append("AI 摘要：").append(ticket.getAiSummary()).append("\n");
        }
        List<TicketOperationLog> logs = logMapper.selectList(new LambdaQueryWrapper<TicketOperationLog>()
                .eq(TicketOperationLog::getTicketId, id).orderByAsc(TicketOperationLog::getCreateTime));
        String remarks = logs.stream().filter(l -> StringUtils.hasText(l.getRemark()))
                .map(l -> "- " + TicketOperation.labelOf(l.getOperation()) + "：" + l.getRemark())
                .collect(Collectors.joining("\n"));
        if (StringUtils.hasText(remarks)) {
            content.append("处理过程：\n").append(remarks).append("\n");
        }
        return content.toString();
    }

    /** 新建待审核知识草稿（status=0 + review_status=0 双重保证不会被检索到） */
    private KbDocument createKbDraft(Ticket ticket, Long uploaderId) {
        String baseName = "工单 #" + ticket.getId() + " " + ticket.getTitle();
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
        doc.setCategory(StringUtils.hasText(ticket.getCategory()) ? ticket.getCategory() : "工单沉淀");
        doc.setStatus(0);
        doc.setReviewStatus(0);
        doc.setSourceType("TICKET");
        doc.setSourceId(ticket.getId());
        doc.setVersion(1);
        doc.setChunkCount(0);
        doc.setUploaderId(uploaderId);
        doc.setContent(buildKbDraftContent(ticket));
        doc.setCreateTime(now);
        doc.setUpdateTime(now);
        kbDocumentMapper.insert(doc);
        auditService.record("TICKET_TO_KB", "TICKET", String.valueOf(ticket.getId()), "沉淀知识草稿：" + docName);
        return doc;
    }

    /**
     * 工单解决后自动生成待审核知识草稿（v3.3 工单回流审核）：
     * 只入草稿不直接进向量库，避免错误/不完整的处理经验污染知识库；由 kb:review 人员审核通过后才发布。
     */
    private void autoDraftKbAfterCommit(Long ticketId) {
        Runnable task = () -> {
            try {
                Ticket ticket = ticketMapper.selectById(ticketId);
                if (ticket == null) {
                    return;
                }
                Long exists = kbDocumentMapper.selectCount(new LambdaQueryWrapper<KbDocument>()
                        .eq(KbDocument::getSourceType, "TICKET")
                        .eq(KbDocument::getSourceId, ticketId)
                        .in(KbDocument::getReviewStatus, 0, 1));
                if (exists != null && exists > 0) {
                    return; // 已有待审/已发布草稿，避免重复沉淀
                }
                createKbDraft(ticket, ticket.getCreatorId());
            } catch (Exception e) {
                log.warn("工单自动沉淀知识草稿失败（不影响主流程）: ticketId={}, reason={}", ticketId, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    // ==================== 内部工具 ====================

    /** 被合并的源单只允许查看与评价，其它流转统一返回 40001 */
    /** 服务申请审批中的工单禁止指派/转派/关闭，避免审批未通过就被处理 */
    private void assertNotInApproval(Ticket ticket) {
        if (ticket.getApprovalStatus() != null && ticket.getApprovalStatus() == 1) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "服务申请审批中，暂不可操作");
        }
    }

    private void assertNotMerged(Ticket ticket) {
        if (ticket.getMergeIntoId() != null) {
            throw new BusinessException(ResultCode.TICKET_STATUS_INVALID,
                    "该工单已合并至 #" + ticket.getMergeIntoId() + "，不能再执行该操作");
        }
    }

    private void fireAutomation(String event, Long ticketId) {
        AutomationService automationService = automationServiceProvider.getIfAvailable();
        if (automationService == null) {
            return;
        }
        try {
            automationService.onEvent(event, ticketId);
        } catch (Exception e) {
            // 自动化是增强能力，执行失败不能影响工单主流程
            log.warn("自动化规则执行失败（不影响主流程）: event={}, ticketId={}, reason={}", event, ticketId, e.getMessage());
        }
    }

    private String relationTypeName(int type) {
        return switch (type) {
            case 1 -> "重复";
            case 2 -> "被阻塞";
            default -> "关联";
        };
    }

    private Map<String, Object> relationVo(TicketRelation relation, String direction, Ticket related) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", relation.getId());
        vo.put("direction", direction);
        vo.put("relationType", relation.getRelationType());
        vo.put("relationTypeName", relationTypeName(relation.getRelationType() == null ? 0 : relation.getRelationType()));
        vo.put("relatedTicketId", "OUT".equals(direction) ? relation.getRelatedTicketId() : relation.getTicketId());
        vo.put("title", related == null ? null : related.getTitle());
        vo.put("status", related == null ? null : related.getStatus());
        vo.put("statusName", related == null ? null : TicketStatus.descOf(related.getStatus()));
        vo.put("createTime", relation.getCreateTime());
        return vo;
    }

    public Ticket requireTicket(Long id) {
        Ticket ticket = ticketMapper.selectById(id);
        if (ticket == null) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
        }
        return ticket;
    }

    private User requireEngineer(Long handlerId) {
        User handler = userMapper.selectById(handlerId);
        if (handler == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理人不存在");
        }
        if (handler.getEnabled() != null && handler.getEnabled() == 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理人已停用");
        }
        if (!Integer.valueOf(Role.ENGINEER).equals(handler.getRole())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理人必须是工程师");
        }
        return handler;
    }

    private Department requireDept(Long groupId) {
        Department dept = departmentMapper.selectById(groupId);
        if (dept == null || (dept.getEnabled() != null && dept.getEnabled() == 0)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理组不存在或已停用");
        }
        return dept;
    }

    private void notify(Long userId, String type, String title, String content, Long ticketId) {
        notificationService.notify(userId, type, title, content, "TICKET", ticketId);
    }

    private void evictTicket(Long id) {
        ticketCache.evict(id);
        grabStore.evictStatus(id);
    }

    private void addLog(Long ticketId, Long operatorId, String operation, String remark) {
        TicketOperationLog opLog = new TicketOperationLog();
        opLog.setTicketId(ticketId);
        opLog.setOperatorId(operatorId);
        opLog.setOperation(operation);
        opLog.setRemark(remark);
        logMapper.insert(opLog);
    }

    private List<TicketVO> toVOList(List<Ticket> tickets) {
        if (tickets.isEmpty()) {
            return List.of();
        }
        Set<Long> userIds = new HashSet<>();
        Set<Long> groupIds = new HashSet<>();
        for (Ticket ticket : tickets) {
            userIds.add(ticket.getCreatorId());
            userIds.add(ticket.getHandlerId());
            if (ticket.getGroupId() != null) {
                groupIds.add(ticket.getGroupId());
            }
        }
        Map<Long, String> usernames = loadUsernames(userIds);
        Map<Long, String> groupNames = loadGroupNames(groupIds);
        List<TicketVO> result = new ArrayList<>(tickets.size());
        for (Ticket ticket : tickets) {
            TicketVO vo = new TicketVO();
            fill(vo, ticket, usernames, groupNames);
            result.add(vo);
        }
        return result;
    }

    private TicketVO toVO(Ticket ticket) {
        Set<Long> userIds = new HashSet<>();
        userIds.add(ticket.getCreatorId());
        userIds.add(ticket.getHandlerId());
        TicketVO vo = new TicketVO();
        fill(vo, ticket, loadUsernames(userIds), loadGroupNames(ticket.getGroupId()));
        return vo;
    }

    private void fill(TicketVO vo, Ticket ticket, Map<Long, String> usernames, Map<Long, String> groupNames) {
        BeanUtils.copyProperties(ticket, vo);
        vo.setStatusName(TicketStatus.descOf(ticket.getStatus()));
        vo.setPriorityName(TicketPriority.descOf(ticket.getPriority()));
        vo.setSlaStatusName(slaStatusName(ticket.getSlaStatus()));
        vo.setCreatorName(usernames.get(ticket.getCreatorId()));
        vo.setHandlerName(ticket.getHandlerId() == null ? null : usernames.get(ticket.getHandlerId()));
        vo.setGroupName(ticket.getGroupId() == null ? null : groupNames.get(ticket.getGroupId()));
    }

    private String slaStatusName(Integer slaStatus) {
        if (slaStatus == null) {
            return SLA_NAME_NORMAL;
        }
        return switch (slaStatus) {
            case 1 -> SLA_NAME_WARN;
            case 2 -> SLA_NAME_BREACH;
            default -> SLA_NAME_NORMAL;
        };
    }

    /** 批量查用户名，避免列表逐条查库造成 N+1 */
    private Map<Long, String> loadUsernames(Collection<Long> ids) {
        Set<Long> distinctIds = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectByIds(distinctIds).stream()
                .collect(Collectors.toMap(User::getId, u -> StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername()));
    }

    private Map<Long, String> loadGroupNames(Collection<Long> ids) {
        Set<Long> distinctIds = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (distinctIds.isEmpty()) {
            return Map.of();
        }
        return departmentMapper.selectByIds(distinctIds).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
    }

    private Map<Long, String> loadGroupNames(Long groupId) {
        if (groupId == null) {
            return Map.of();
        }
        Department dept = departmentMapper.selectById(groupId);
        return dept == null ? Map.of() : Map.of(dept.getId(), dept.getName());
    }
}
