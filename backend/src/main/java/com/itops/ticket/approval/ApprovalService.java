package com.itops.ticket.approval;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.ApprovalDtos;
import com.itops.ticket.entity.ApprovalInstance;
import com.itops.ticket.entity.ApprovalRecord;
import com.itops.ticket.entity.ApprovalTask;
import com.itops.ticket.entity.ApprovalTemplate;
import com.itops.ticket.entity.ApprovalTemplateNode;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.ApprovalInstanceMapper;
import com.itops.ticket.mapper.ApprovalRecordMapper;
import com.itops.ticket.mapper.ApprovalTaskMapper;
import com.itops.ticket.mapper.ApprovalTemplateMapper;
import com.itops.ticket.mapper.ApprovalTemplateNodeMapper;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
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
 * 轻量串行审批引擎：模板（节点）→ 实例 → 待办任务 → 留痕记录。
 * 节点内多审批人时任一处理即推进；所有状态流转使用条件更新防并发重复处理。
 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ApprovalTemplateMapper templateMapper;
    private final ApprovalTemplateNodeMapper nodeMapper;
    private final ApprovalInstanceMapper instanceMapper;
    private final ApprovalTaskMapper taskMapper;
    private final ApprovalRecordMapper recordMapper;
    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final NotificationService notificationService;
    /**
     * 用 ObjectProvider 延迟解析回调实现：ChangeService 依赖 ApprovalService，
     * 若在此直接注入 List<ApprovalCallback> 会形成构造期循环依赖。
     */
    private final ObjectProvider<ApprovalCallback> callbacks;

    // ==================== 模板管理 ====================

    public List<Map<String, Object>> listTemplates(String bizType) {
        List<ApprovalTemplate> templates = templateMapper.selectList(new LambdaQueryWrapper<ApprovalTemplate>()
                .eq(StringUtils.hasText(bizType), ApprovalTemplate::getBizType, bizType)
                .orderByAsc(ApprovalTemplate::getId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (ApprovalTemplate t : templates) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("template", t);
            vo.put("nodes", nodesOf(t.getId()));
            result.add(vo);
        }
        return result;
    }

    public Map<String, Object> templateDetail(Long id) {
        ApprovalTemplate t = templateMapper.selectById(id);
        if (t == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "审批模板不存在");
        }
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("template", t);
        vo.put("nodes", nodesOf(id));
        return vo;
    }

    @Transactional
    public Map<String, Object> saveTemplate(Long id, ApprovalDtos.TemplateRequest req, LoginUser operator) {
        if (req == null || !StringUtils.hasText(req.name()) || !StringUtils.hasText(req.bizType())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "模板名称与业务类型不能为空");
        }
        if (req.nodes() == null || req.nodes().isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "至少配置一个审批节点");
        }
        for (ApprovalDtos.NodeRequest n : req.nodes()) {
            if (!StringUtils.hasText(n.nodeName()) || !List.of("ROLE", "USER", "LEADER").contains(n.approverType())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "节点名称不能为空，审批人类型仅支持 ROLE/USER/LEADER");
            }
            if ("ROLE".equals(n.approverType()) && !StringUtils.hasText(n.approverValue())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "角色审批节点必须指定角色编码");
            }
            if ("USER".equals(n.approverType())) {
                try {
                    Long.parseLong(n.approverValue());
                } catch (Exception e) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "指定人审批节点必须填写用户 ID");
                }
            }
            if (n.timeoutMinutes() != null && n.timeoutMinutes() < 1) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "审批时限必须为正整数（分钟）");
            }
            if (StringUtils.hasText(n.timeoutAction()) && !List.of("REMIND", "AUTO_APPROVE").contains(n.timeoutAction())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "超时动作仅支持 REMIND / AUTO_APPROVE");
            }
        }
        LocalDateTime now = LocalDateTime.now();
        ApprovalTemplate template;
        if (id == null) {
            template = new ApprovalTemplate();
            template.setCreateTime(now);
        } else {
            template = templateMapper.selectById(id);
            if (template == null) {
                throw new BusinessException(ResultCode.NOT_FOUND, "审批模板不存在");
            }
        }
        template.setName(req.name().trim());
        template.setBizType(req.bizType().trim().toUpperCase());
        template.setDescription(req.description());
        template.setEnabled(req.enabled() == null ? 1 : (req.enabled() ? 1 : 0));
        template.setUpdateTime(now);
        if (id == null) {
            templateMapper.insert(template);
        } else {
            templateMapper.updateById(template);
            nodeMapper.delete(new LambdaQueryWrapper<ApprovalTemplateNode>().eq(ApprovalTemplateNode::getTemplateId, id));
        }
        int no = 1;
        for (ApprovalDtos.NodeRequest n : req.nodes()) {
            ApprovalTemplateNode node = new ApprovalTemplateNode();
            node.setTemplateId(template.getId());
            node.setNodeNo(no++);
            node.setNodeName(n.nodeName().trim());
            node.setApproverType(n.approverType());
            node.setApproverValue(StringUtils.hasText(n.approverValue()) ? n.approverValue().trim() : null);
            node.setTimeoutMinutes(n.timeoutMinutes());
            node.setTimeoutAction(n.timeoutMinutes() == null ? "REMIND"
                    : (StringUtils.hasText(n.timeoutAction()) ? n.timeoutAction().trim().toUpperCase() : "REMIND"));
            node.setCreateTime(now);
            nodeMapper.insert(node);
        }
        return templateDetail(template.getId());
    }

    public void setTemplateStatus(Long id, boolean enabled) {
        ApprovalTemplate t = templateMapper.selectById(id);
        if (t == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "审批模板不存在");
        }
        t.setEnabled(enabled ? 1 : 0);
        t.setUpdateTime(LocalDateTime.now());
        templateMapper.updateById(t);
    }

    // ==================== 发起与处理 ====================

    @Transactional
    public ApprovalInstance start(String bizType, Long bizId, Long templateId, String title, Long applicantId) {
        ApprovalTemplate template = templateMapper.selectById(templateId);
        if (template == null || template.getEnabled() == null || template.getEnabled() != 1) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "审批模板不存在或已停用");
        }
        if (!template.getBizType().equalsIgnoreCase(bizType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "审批模板与业务类型不匹配");
        }
        List<ApprovalTemplateNode> nodes = nodesOf(templateId);
        if (nodes.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "审批模板未配置节点");
        }
        LocalDateTime now = LocalDateTime.now();
        ApprovalInstance instance = new ApprovalInstance();
        instance.setTemplateId(templateId);
        instance.setBizType(bizType);
        instance.setBizId(bizId);
        instance.setTitle(title);
        instance.setStatus(0);
        instance.setCurrentNodeNo(nodes.get(0).getNodeNo());
        instance.setApplicantId(applicantId);
        instance.setCreateTime(now);
        instance.setUpdateTime(now);
        instanceMapper.insert(instance);

        createTasks(instance, nodes.get(0), applicantId);
        addRecord(instance.getId(), null, applicantId, "SUBMIT", "提交审批");
        return instance;
    }

    @Transactional
    public ApprovalInstance approve(Long instanceId, String comment, LoginUser operator) {
        ApprovalInstance instance = requireInstance(instanceId);
        if (instance.getStatus() != 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        ApprovalTask task = findPendingTask(instance, operator.getId());
        if (!finishTaskAndAdvance(instance, task, operator.getId(), comment, "APPROVE")) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        return requireInstance(instanceId);
    }

    /**
     * 完成任务并按节点推进：任务用条件更新（status=0）防并发重复处理；节点内任一审批人处理即失效其他待办；
     * 有下一节点则生成下一节点任务，否则实例通过并触发业务回调。
     */
    private boolean finishTaskAndAdvance(ApprovalInstance instance, ApprovalTask task, Long actorId, String comment, String action) {
        int rows = taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                .eq(ApprovalTask::getId, task.getId()).eq(ApprovalTask::getStatus, 0)
                .set(ApprovalTask::getStatus, 1)
                .set(ApprovalTask::getComment, comment)
                .set(ApprovalTask::getHandledTime, LocalDateTime.now()));
        if (rows == 0) {
            return false;
        }
        addRecord(instance.getId(), task.getId(), actorId, action, comment);
        invalidateOtherTasks(instance.getId(), instance.getCurrentNodeNo(), task.getId());
        ApprovalTemplateNode next = nextNode(instance.getTemplateId(), instance.getCurrentNodeNo());
        if (next != null) {
            int moved = instanceMapper.update(null, new LambdaUpdateWrapper<ApprovalInstance>()
                    .eq(ApprovalInstance::getId, instance.getId())
                    .eq(ApprovalInstance::getStatus, 0)
                    .eq(ApprovalInstance::getCurrentNodeNo, instance.getCurrentNodeNo())
                    .set(ApprovalInstance::getCurrentNodeNo, next.getNodeNo())
                    .set(ApprovalInstance::getUpdateTime, LocalDateTime.now()));
            if (moved == 0) {
                throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
            }
            createTasks(instance, next, instance.getApplicantId());
            return true;
        }
        int finished = instanceMapper.update(null, new LambdaUpdateWrapper<ApprovalInstance>()
                .eq(ApprovalInstance::getId, instance.getId())
                .eq(ApprovalInstance::getStatus, 0)
                .eq(ApprovalInstance::getCurrentNodeNo, instance.getCurrentNodeNo())
                .set(ApprovalInstance::getStatus, 1)
                .set(ApprovalInstance::getUpdateTime, LocalDateTime.now()));
        if (finished == 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        fireCallback(instance.getBizType(), instance.getBizId(), true);
        return true;
    }

    /**
     * 扫描超时审批任务：REMIND 节点发催办通知（条件更新 reminded 0→1 保证只催一次），
     * AUTO_APPROVE 节点由系统自动同意并推进下一节点或结束实例。
     * 定时任务每分钟调用，也可通过 POST /api/approvals/scan-timeout 手动补偿触发。
     */
    @Transactional
    public Map<String, Object> scanTimeoutTasks() {
        LocalDateTime now = LocalDateTime.now();
        List<ApprovalTask> overdue = taskMapper.selectList(new LambdaQueryWrapper<ApprovalTask>()
                .eq(ApprovalTask::getStatus, 0)
                .isNotNull(ApprovalTask::getDeadline)
                .le(ApprovalTask::getDeadline, now)
                .orderByAsc(ApprovalTask::getId)
                .last("LIMIT 200"));
        int reminded = 0;
        int approved = 0;
        int skipped = 0;
        for (ApprovalTask task : overdue) {
            ApprovalInstance instance = instanceMapper.selectById(task.getInstanceId());
            if (instance == null || instance.getStatus() != 0
                    || !Objects.equals(instance.getCurrentNodeNo(), task.getNodeNo())) {
                skipped++;
                continue;
            }
            ApprovalTemplateNode node = nodeMapper.selectOne(new LambdaQueryWrapper<ApprovalTemplateNode>()
                    .eq(ApprovalTemplateNode::getTemplateId, instance.getTemplateId())
                    .eq(ApprovalTemplateNode::getNodeNo, task.getNodeNo())
                    .last("LIMIT 1"));
            String action = node == null || !StringUtils.hasText(node.getTimeoutAction())
                    ? "REMIND" : node.getTimeoutAction().trim().toUpperCase();
            if ("AUTO_APPROVE".equals(action)) {
                boolean done = finishTaskAndAdvance(instance, task, task.getApproverId(),
                        "审批超时，系统自动通过", "AUTO_APPROVE");
                if (done) {
                    notificationService.notify(instance.getApplicantId(), "APPROVAL", "审批超时自动通过",
                            "审批「" + instance.getTitle() + "」节点「" + task.getNodeName() + "」超时，系统已自动通过",
                            "APPROVAL", instance.getId());
                    approved++;
                } else {
                    skipped++;
                }
            } else {
                int rows = taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                        .eq(ApprovalTask::getId, task.getId())
                        .eq(ApprovalTask::getStatus, 0)
                        .eq(ApprovalTask::getReminded, 0)
                        .set(ApprovalTask::getReminded, 1));
                if (rows > 0) {
                    notificationService.notify(task.getApproverId(), "APPROVAL", "审批超时催办",
                            "审批「" + instance.getTitle() + "」节点「" + task.getNodeName() + "」已超过审批时限，请尽快处理",
                            "APPROVAL", instance.getId());
                    addRecord(instance.getId(), task.getId(), task.getApproverId(), "REMIND", "审批超时自动催办");
                    reminded++;
                } else {
                    skipped++;
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scanned", overdue.size());
        result.put("reminded", reminded);
        result.put("approved", approved);
        result.put("skipped", skipped);
        return result;
    }

    @Transactional
    public ApprovalInstance reject(Long instanceId, String comment, LoginUser operator) {
        ApprovalInstance instance = requireInstance(instanceId);
        if (instance.getStatus() != 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        ApprovalTask task = findPendingTask(instance, operator.getId());
        int rows = taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                .eq(ApprovalTask::getId, task.getId()).eq(ApprovalTask::getStatus, 0)
                .set(ApprovalTask::getStatus, 2)
                .set(ApprovalTask::getComment, comment)
                .set(ApprovalTask::getHandledTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        addRecord(instanceId, task.getId(), operator.getId(), "REJECT", comment);
        // 驳回后整个实例结束，所有待办失效
        taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId).eq(ApprovalTask::getStatus, 0)
                .set(ApprovalTask::getStatus, 3));
        int finished = instanceMapper.update(null, new LambdaUpdateWrapper<ApprovalInstance>()
                .eq(ApprovalInstance::getId, instanceId).eq(ApprovalInstance::getStatus, 0)
                .set(ApprovalInstance::getStatus, 2)
                .set(ApprovalInstance::getUpdateTime, LocalDateTime.now()));
        if (finished == 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        fireCallback(instance.getBizType(), instance.getBizId(), false);
        return requireInstance(instanceId);
    }

    @Transactional
    public ApprovalInstance withdraw(Long instanceId, LoginUser operator) {
        ApprovalInstance instance = requireInstance(instanceId);
        if (instance.getStatus() != 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        if (!Objects.equals(instance.getApplicantId(), operator.getId()) && !operator.isManager()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "仅申请人可撤回审批");
        }
        int rows = instanceMapper.update(null, new LambdaUpdateWrapper<ApprovalInstance>()
                .eq(ApprovalInstance::getId, instanceId).eq(ApprovalInstance::getStatus, 0)
                .set(ApprovalInstance::getStatus, 3)
                .set(ApprovalInstance::getUpdateTime, LocalDateTime.now()));
        if (rows == 0) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID);
        }
        taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId).eq(ApprovalTask::getStatus, 0)
                .set(ApprovalTask::getStatus, 3));
        addRecord(instanceId, null, operator.getId(), "WITHDRAW", "撤回审批");
        fireCallback(instance.getBizType(), instance.getBizId(), null);
        return requireInstance(instanceId);
    }

    // ==================== 查询 ====================

    public PageResult<Map<String, Object>> todo(LoginUser operator, long page, long size) {
        Page<ApprovalTask> result = taskMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<ApprovalTask>()
                        .eq(ApprovalTask::getApproverId, operator.getId())
                        .eq(ApprovalTask::getStatus, 0)
                        .orderByDesc(ApprovalTask::getCreateTime)
                        .orderByDesc(ApprovalTask::getId));
        List<Map<String, Object>> records = new ArrayList<>();
        for (ApprovalTask task : result.getRecords()) {
            ApprovalInstance instance = instanceMapper.selectById(task.getInstanceId());
            if (instance == null || instance.getStatus() != 0 || !Objects.equals(instance.getCurrentNodeNo(), task.getNodeNo())) {
                continue;
            }
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("taskId", task.getId());
            vo.put("instanceId", instance.getId());
            vo.put("title", instance.getTitle());
            vo.put("bizType", instance.getBizType());
            vo.put("bizId", instance.getBizId());
            vo.put("nodeNo", task.getNodeNo());
            vo.put("nodeName", task.getNodeName());
            vo.put("applicantName", username(instance.getApplicantId()));
            vo.put("createTime", instance.getCreateTime());
            records.add(vo);
        }
        return new PageResult<>(records, result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    public PageResult<ApprovalInstance> mine(LoginUser operator, long page, long size) {
        Page<ApprovalInstance> result = instanceMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<ApprovalInstance>()
                        .eq(ApprovalInstance::getApplicantId, operator.getId())
                        .orderByDesc(ApprovalInstance::getCreateTime)
                        .orderByDesc(ApprovalInstance::getId));
        return new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }

    public Map<String, Object> detail(Long instanceId, LoginUser operator) {
        ApprovalInstance instance = requireInstance(instanceId);
        boolean involved = Objects.equals(instance.getApplicantId(), operator.getId())
                || operator.isManager() || operator.hasPerm("approval:manage")
                || taskMapper.selectCount(new LambdaQueryWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId).eq(ApprovalTask::getApproverId, operator.getId())) > 0;
        if (!involved) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        List<ApprovalTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId).orderByAsc(ApprovalTask::getNodeNo).orderByAsc(ApprovalTask::getId));
        List<Map<String, Object>> taskVos = new ArrayList<>();
        for (ApprovalTask t : tasks) {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("id", t.getId());
            vo.put("nodeNo", t.getNodeNo());
            vo.put("nodeName", t.getNodeName());
            vo.put("approverId", t.getApproverId());
            vo.put("approverName", username(t.getApproverId()));
            vo.put("status", t.getStatus());
            vo.put("comment", t.getComment());
            vo.put("handledTime", t.getHandledTime());
            vo.put("deadline", t.getDeadline());
            vo.put("reminded", t.getReminded());
            taskVos.add(vo);
        }
        List<ApprovalRecord> records = recordMapper.selectList(new LambdaQueryWrapper<ApprovalRecord>()
                .eq(ApprovalRecord::getInstanceId, instanceId).orderByAsc(ApprovalRecord::getId));
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("instance", instance);
        vo.put("nodes", nodesOf(instance.getTemplateId()));
        vo.put("tasks", taskVos);
        vo.put("records", records);
        vo.put("applicantName", username(instance.getApplicantId()));
        return vo;
    }

    // ==================== 内部工具 ====================

    private ApprovalInstance requireInstance(Long id) {
        ApprovalInstance instance = instanceMapper.selectById(id);
        if (instance == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "审批实例不存在");
        }
        return instance;
    }

    private List<ApprovalTemplateNode> nodesOf(Long templateId) {
        return nodeMapper.selectList(new LambdaQueryWrapper<ApprovalTemplateNode>()
                .eq(ApprovalTemplateNode::getTemplateId, templateId)
                .orderByAsc(ApprovalTemplateNode::getNodeNo));
    }

    private ApprovalTemplateNode nextNode(Long templateId, int currentNodeNo) {
        return nodeMapper.selectOne(new LambdaQueryWrapper<ApprovalTemplateNode>()
                .eq(ApprovalTemplateNode::getTemplateId, templateId)
                .gt(ApprovalTemplateNode::getNodeNo, currentNodeNo)
                .orderByAsc(ApprovalTemplateNode::getNodeNo)
                .last("LIMIT 1"));
    }

    private ApprovalTask findPendingTask(ApprovalInstance instance, Long approverId) {
        ApprovalTask task = taskMapper.selectOne(new LambdaQueryWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instance.getId())
                .eq(ApprovalTask::getNodeNo, instance.getCurrentNodeNo())
                .eq(ApprovalTask::getApproverId, approverId)
                .eq(ApprovalTask::getStatus, 0)
                .last("LIMIT 1"));
        if (task == null) {
            throw new BusinessException(ResultCode.APPROVAL_STATUS_INVALID, "当前节点没有待你处理的审批任务");
        }
        return task;
    }

    private void invalidateOtherTasks(Long instanceId, Integer nodeNo, Long keepTaskId) {
        taskMapper.update(null, new LambdaUpdateWrapper<ApprovalTask>()
                .eq(ApprovalTask::getInstanceId, instanceId)
                .eq(ApprovalTask::getNodeNo, nodeNo)
                .eq(ApprovalTask::getStatus, 0)
                .ne(ApprovalTask::getId, keepTaskId)
                .set(ApprovalTask::getStatus, 3));
    }

    private void createTasks(ApprovalInstance instance, ApprovalTemplateNode node, Long applicantId) {
        List<Long> approvers = resolveApprovers(node, applicantId);
        if (approvers.isEmpty()) {
            throw new BusinessException(ResultCode.APPROVAL_NO_APPROVER,
                    "审批节点「" + node.getNodeName() + "」无法解析审批人，请检查模板配置或组长设置");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime deadline = node.getTimeoutMinutes() != null && node.getTimeoutMinutes() > 0
                ? now.plusMinutes(node.getTimeoutMinutes()) : null;
        for (Long approverId : approvers) {
            ApprovalTask task = new ApprovalTask();
            task.setInstanceId(instance.getId());
            task.setNodeNo(node.getNodeNo());
            task.setNodeName(node.getNodeName());
            task.setApproverId(approverId);
            task.setStatus(0);
            task.setDeadline(deadline);
            task.setReminded(0);
            task.setCreateTime(now);
            taskMapper.insert(task);
            notificationService.notify(approverId, "APPROVAL", "待审批：" + instance.getTitle(),
                    "审批节点「" + node.getNodeName() + "」等待你处理", "APPROVAL", instance.getId());
        }
    }

    private List<Long> resolveApprovers(ApprovalTemplateNode node, Long applicantId) {
        List<Long> ids = new ArrayList<>();
        String type = node.getApproverType();
        if ("ROLE".equals(type)) {
            Integer role = roleCodeToInt(node.getApproverValue());
            if (role != null) {
                userMapper.selectList(new LambdaQueryWrapper<User>().eq(User::getRole, role).eq(User::getEnabled, 1))
                        .forEach(u -> ids.add(u.getId()));
            }
        } else if ("USER".equals(type)) {
            try {
                Long uid = Long.parseLong(node.getApproverValue());
                User user = userMapper.selectById(uid);
                if (user != null && (user.getEnabled() == null || user.getEnabled() == 1)) {
                    ids.add(uid);
                }
            } catch (Exception ignored) {
            }
        } else if ("LEADER".equals(type)) {
            User applicant = userMapper.selectById(applicantId);
            Long leaderId = null;
            if (applicant != null && applicant.getDeptId() != null) {
                Department dept = departmentMapper.selectById(applicant.getDeptId());
                if (dept != null) {
                    leaderId = dept.getLeaderId();
                }
            }
            if (leaderId != null) {
                ids.add(leaderId);
            } else {
                // 处理组未配置组长时回退到服务台主管角色，保证演示与空库可用
                userMapper.selectList(new LambdaQueryWrapper<User>()
                                .eq(User::getRole, 1).eq(User::getEnabled, 1))
                        .forEach(u -> ids.add(u.getId()));
            }
        }
        return ids.stream().distinct().toList();
    }

    private Integer roleCodeToInt(String code) {
        if (!StringUtils.hasText(code)) {
            return null;
        }
        return switch (code.trim().toUpperCase()) {
            case "ADMIN" -> 0;
            case "SUPERVISOR" -> 1;
            case "ENGINEER" -> 2;
            case "EMPLOYEE" -> 3;
            default -> null;
        };
    }

    private void addRecord(Long instanceId, Long taskId, Long operatorId, String action, String comment) {
        ApprovalRecord record = new ApprovalRecord();
        record.setInstanceId(instanceId);
        record.setTaskId(taskId);
        record.setApproverId(operatorId);
        record.setApproverName(username(operatorId));
        record.setAction(action);
        record.setComment(comment);
        record.setCreateTime(LocalDateTime.now());
        recordMapper.insert(record);
    }

    private void fireCallback(String bizType, Long bizId, Boolean approved) {
        for (ApprovalCallback callback : callbacks.orderedStream().toList()) {
            if (callback.bizType().equalsIgnoreCase(bizType)) {
                if (approved == null) {
                    callback.onWithdrawn(bizId);
                } else if (approved) {
                    callback.onApproved(bizId);
                } else {
                    callback.onRejected(bizId);
                }
                return;
            }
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
