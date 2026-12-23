package com.itops.ticket.oncall;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.OncallDtos;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.OncallSchedule;
import com.itops.ticket.entity.User;
import com.itops.ticket.entity.UserSkill;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.OncallScheduleMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.mapper.UserSkillMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 值班排班与用户技能维护（v3.1-H） */
@Service
@RequiredArgsConstructor
public class OncallService {

    private static final Pattern SKILL_CODE = Pattern.compile("^[A-Z0-9_]{1,32}$");

    private final OncallScheduleMapper scheduleMapper;
    private final UserSkillMapper userSkillMapper;
    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final AuditService auditService;

    // ==================== 排班 ====================

    public List<Map<String, Object>> list(Long deptId, String from, String to) {
        LocalDate start = parseDate(from, "from");
        LocalDate end = parseDate(to, "to");
        LambdaQueryWrapper<OncallSchedule> wrapper = new LambdaQueryWrapper<OncallSchedule>()
                .eq(deptId != null, OncallSchedule::getDeptId, deptId)
                .ge(start != null, OncallSchedule::getEndDate, start)
                .le(end != null, OncallSchedule::getStartDate, end)
                .orderByAsc(OncallSchedule::getStartDate).orderByAsc(OncallSchedule::getId);
        return toVoList(scheduleMapper.selectList(wrapper));
    }

    public List<Map<String, Object>> today(Long deptId) {
        LocalDate today = LocalDate.now();
        return list(deptId, today.toString(), today.toString());
    }

    @Transactional
    public Map<String, Object> save(Long id, OncallDtos.ScheduleRequest req, LoginUser operator) {
        if (req == null || req.deptId() == null || req.primaryUserId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理组与主值班人不能为空");
        }
        LocalDate start = parseDate(req.startDate(), "startDate");
        LocalDate end = parseDate(req.endDate(), "endDate");
        if (start == null || end == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请填写排班起止日期");
        }
        if (end.isBefore(start)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "结束日期不能早于开始日期");
        }
        Department dept = departmentMapper.selectById(req.deptId());
        if (dept == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "处理组不存在");
        }
        requireUser(req.primaryUserId(), "主值班人");
        if (req.backupUserId() != null) {
            requireUser(req.backupUserId(), "备班人");
        }
        // 同组日期区间不允许重叠（含边界），避免同一天出现两个值班人
        Long overlap = scheduleMapper.selectCount(new LambdaQueryWrapper<OncallSchedule>()
                .eq(OncallSchedule::getDeptId, req.deptId())
                .ne(id != null, OncallSchedule::getId, id)
                .le(OncallSchedule::getStartDate, end)
                .ge(OncallSchedule::getEndDate, start));
        if (overlap != null && overlap > 0) {
            throw new BusinessException(ResultCode.ONCALL_OVERLAP, "该处理组在所选日期区间内已存在排班");
        }
        OncallSchedule schedule;
        if (id == null) {
            schedule = new OncallSchedule();
            schedule.setCreateTime(LocalDateTime.now());
        } else {
            schedule = scheduleMapper.selectById(id);
            if (schedule == null) {
                throw new BusinessException(ResultCode.NOT_FOUND, "排班记录不存在");
            }
        }
        schedule.setDeptId(req.deptId());
        schedule.setStartDate(start);
        schedule.setEndDate(end);
        schedule.setPrimaryUserId(req.primaryUserId());
        schedule.setBackupUserId(req.backupUserId());
        schedule.setRemark(req.remark());
        if (id == null) {
            scheduleMapper.insert(schedule);
        } else {
            scheduleMapper.updateById(schedule);
        }
        auditService.record("ONCALL_SAVE", "ONCALL", String.valueOf(schedule.getId()),
                "保存排班 " + dept.getName() + " " + start + "~" + end);
        return toVo(schedule, Map.of(), Map.of(dept.getId(), dept.getName()));
    }

    @Transactional
    public void delete(Long id, LoginUser operator) {
        OncallSchedule schedule = scheduleMapper.selectById(id);
        if (schedule == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "排班记录不存在");
        }
        scheduleMapper.deleteById(id);
        auditService.record("ONCALL_DELETE", "ONCALL", String.valueOf(id), "删除排班 #" + id);
    }

    // ==================== 技能 ====================

    public List<Map<String, Object>> listSkills(Long deptId) {
        LambdaQueryWrapper<User> userWrapper = new LambdaQueryWrapper<User>()
                .eq(User::getEnabled, 1)
                .eq(deptId != null, User::getDeptId, deptId)
                .orderByAsc(User::getId);
        List<User> users = userMapper.selectList(userWrapper);
        if (users.isEmpty()) {
            return List.of();
        }
        List<Long> userIds = users.stream().map(User::getId).toList();
        Map<Long, List<UserSkill>> skillMap = new LinkedHashMap<>();
        for (UserSkill skill : userSkillMapper.selectList(new LambdaQueryWrapper<UserSkill>()
                .in(UserSkill::getUserId, userIds).orderByAsc(UserSkill::getId))) {
            skillMap.computeIfAbsent(skill.getUserId(), k -> new ArrayList<>()).add(skill);
        }
        Set<Long> deptIds = users.stream().map(User::getDeptId).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> deptNames = deptIds.isEmpty() ? Map.of() : departmentMapper.selectByIds(deptIds).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
        return users.stream().map(user -> {
            Map<String, Object> vo = new LinkedHashMap<>();
            vo.put("userId", user.getId());
            vo.put("username", user.getUsername());
            vo.put("nickname", user.getNickname());
            vo.put("deptId", user.getDeptId());
            vo.put("deptName", user.getDeptId() == null ? null : deptNames.get(user.getDeptId()));
            vo.put("skills", skillMap.getOrDefault(user.getId(), List.of()).stream().map(s -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", s.getId());
                item.put("skillCode", s.getSkillCode());
                item.put("skillName", s.getSkillName());
                item.put("level", s.getLevel());
                return item;
            }).toList());
            return vo;
        }).toList();
    }

    @Transactional
    public List<Map<String, Object>> saveSkills(Long userId, OncallDtos.SkillsRequest req, LoginUser operator) {
        User user = requireUser(userId, "用户");
        List<OncallDtos.SkillItem> skills = req == null || req.skills() == null ? List.of() : req.skills();
        Set<String> seen = new java.util.HashSet<>();
        for (OncallDtos.SkillItem item : skills) {
            String code = item.skillCode() == null ? "" : item.skillCode().trim().toUpperCase();
            if (!SKILL_CODE.matcher(code).matches()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "技能编码只能由大写字母、数字、下划线组成且不超过 32 位");
            }
            if (!seen.add(code)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "技能编码重复：" + code);
            }
            if (item.level() != null && (item.level() < 1 || item.level() > 3)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "技能等级取值 1~3");
            }
        }
        // 覆盖式保存：先删后插，保证提交结果与页面一致
        userSkillMapper.delete(new LambdaQueryWrapper<UserSkill>().eq(UserSkill::getUserId, userId));
        LocalDateTime now = LocalDateTime.now();
        for (OncallDtos.SkillItem item : skills) {
            UserSkill skill = new UserSkill();
            skill.setUserId(userId);
            skill.setSkillCode(item.skillCode().trim().toUpperCase());
            skill.setSkillName(StringUtils.hasText(item.skillName()) ? item.skillName().trim() : skill.getSkillCode());
            skill.setLevel(item.level() == null ? 1 : item.level());
            skill.setCreateTime(now);
            userSkillMapper.insert(skill);
        }
        auditService.record("SKILL_SAVE", "USER", String.valueOf(userId),
                "保存技能 " + user.getUsername() + "：" + skills.size() + " 项");
        return listSkills(null).stream().filter(m -> userId.equals(m.get("userId"))).toList();
    }

    // ==================== 内部工具 ====================

    private List<Map<String, Object>> toVoList(List<OncallSchedule> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<Long> deptIds = list.stream().map(OncallSchedule::getDeptId).collect(Collectors.toSet());
        Map<Long, String> deptNames = departmentMapper.selectByIds(deptIds).stream()
                .collect(Collectors.toMap(Department::getId, Department::getName));
        Set<Long> userIds = new java.util.HashSet<>();
        list.forEach(s -> {
            userIds.add(s.getPrimaryUserId());
            userIds.add(s.getBackupUserId());
        });
        userIds.remove(null);
        Map<Long, String> userNames = userIds.isEmpty() ? Map.of() : userMapper.selectByIds(userIds).stream()
                .collect(Collectors.toMap(User::getId,
                        u -> StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername()));
        return list.stream().map(s -> toVo(s, userNames, deptNames)).toList();
    }

    private Map<String, Object> toVo(OncallSchedule s, Map<Long, String> userNames, Map<Long, String> deptNames) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", s.getId());
        vo.put("deptId", s.getDeptId());
        vo.put("deptName", deptNames.get(s.getDeptId()));
        vo.put("startDate", s.getStartDate());
        vo.put("endDate", s.getEndDate());
        vo.put("primaryUserId", s.getPrimaryUserId());
        vo.put("primaryUserName", userNames.get(s.getPrimaryUserId()));
        vo.put("backupUserId", s.getBackupUserId());
        vo.put("backupUserName", s.getBackupUserId() == null ? null : userNames.get(s.getBackupUserId()));
        vo.put("remark", s.getRemark());
        vo.put("createTime", s.getCreateTime());
        return vo;
    }

    private User requireUser(Long userId, String label) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, label + "不存在");
        }
        return user;
    }

    private LocalDate parseDate(String text, String field) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            // 兼容前端传 "yyyy-MM-dd" 或带时间的 ISO 字符串
            return LocalDate.parse(text.trim().length() > 10 ? text.trim().substring(0, 10) : text.trim());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, field + " 日期格式应为 yyyy-MM-dd");
        }
    }
}
