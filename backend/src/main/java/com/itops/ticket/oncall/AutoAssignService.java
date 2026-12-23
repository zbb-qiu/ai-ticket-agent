package com.itops.ticket.oncall;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.entity.CategorySkill;
import com.itops.ticket.entity.OncallSchedule;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.entity.UserSkill;
import com.itops.ticket.enums.Role;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.CategorySkillMapper;
import com.itops.ticket.mapper.OncallScheduleMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.mapper.UserSkillMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 智能派单选人：处理组候选池 → 分类技能过滤 → 当日值班人优先 → 处理中负载/技能等级/id 排序。
 * 只负责选人，落库与通知复用 TicketService.assign 链路。
 */
@Service
@RequiredArgsConstructor
public class AutoAssignService {

    private final UserMapper userMapper;
    private final UserSkillMapper userSkillMapper;
    private final OncallScheduleMapper scheduleMapper;
    private final CategorySkillMapper categorySkillMapper;
    private final TicketMapper ticketMapper;

    public record Pick(Long userId, String username, String reason) {
    }

    public Pick pick(Ticket ticket) {
        // 1. 候选池：工单处理组的启用工程师；未分组/组内无人时退回全部启用工程师
        List<User> candidates = loadEngineers(ticket.getGroupId());
        if (candidates.isEmpty() && ticket.getGroupId() != null) {
            candidates = loadEngineers(null);
        }
        if (candidates.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "当前没有可派单的启用工程师");
        }

        // 2. 技能过滤：有分类映射时优先保留具备技能的候选人，全部不匹配则退回不过滤
        Map<Long, List<UserSkill>> skillMap = loadSkills(candidates);
        List<String> requiredSkills = requiredSkills(ticket.getCategory());
        String reason = "按负载与技能选人";
        if (!requiredSkills.isEmpty()) {
            List<User> matched = new ArrayList<>();
            for (User user : candidates) {
                List<UserSkill> skills = skillMap.getOrDefault(user.getId(), List.of());
                if (skills.stream().anyMatch(s -> requiredSkills.contains(s.getSkillCode()))) {
                    matched.add(user);
                }
            }
            if (!matched.isEmpty()) {
                candidates = matched;
                reason = "技能匹配（" + String.join("/", requiredSkills) + "）";
            }
        }

        // 3. 值班优先：当日该组主值班人在候选池中则直接派给值班人
        if (ticket.getGroupId() != null) {
            LocalDate today = LocalDate.now();
            OncallSchedule oncall = scheduleMapper.selectOne(new LambdaQueryWrapper<OncallSchedule>()
                    .eq(OncallSchedule::getDeptId, ticket.getGroupId())
                    .le(OncallSchedule::getStartDate, today)
                    .ge(OncallSchedule::getEndDate, today)
                    .orderByDesc(OncallSchedule::getStartDate)
                    .last("LIMIT 1"));
            if (oncall != null && oncall.getPrimaryUserId() != null) {
                for (User user : candidates) {
                    if (user.getId().equals(oncall.getPrimaryUserId())) {
                        return new Pick(user.getId(), displayName(user), "当日值班人优先");
                    }
                }
            }
        }

        // 4. 排序：处理中工单数升序 → 技能等级降序 → id 升序
        Map<Long, Long> loadMap = new HashMap<>();
        for (User user : candidates) {
            loadMap.put(user.getId(), ticketMapper.selectCount(new LambdaQueryWrapper<Ticket>()
                    .eq(Ticket::getStatus, TicketStatus.PROCESSING.getCode())
                    .eq(Ticket::getHandlerId, user.getId())));
        }
        candidates.sort(Comparator
                .comparingLong((User u) -> loadMap.getOrDefault(u.getId(), 0L))
                .thenComparing(u -> -maxLevel(skillMap.getOrDefault(u.getId(), List.of()), requiredSkills))
                .thenComparing(User::getId));
        User chosen = candidates.get(0);
        return new Pick(chosen.getId(), displayName(chosen),
                reason + "（当前处理中 " + loadMap.getOrDefault(chosen.getId(), 0L) + " 单）");
    }

    private List<User> loadEngineers(Long deptId) {
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, Role.ENGINEER)
                .eq(User::getEnabled, 1)
                .eq(deptId != null, User::getDeptId, deptId)
                .orderByAsc(User::getId));
    }

    private Map<Long, List<UserSkill>> loadSkills(List<User> users) {
        List<Long> ids = users.stream().map(User::getId).toList();
        Map<Long, List<UserSkill>> map = new HashMap<>();
        if (ids.isEmpty()) {
            return map;
        }
        for (UserSkill skill : userSkillMapper.selectList(new LambdaQueryWrapper<UserSkill>().in(UserSkill::getUserId, ids))) {
            map.computeIfAbsent(skill.getUserId(), k -> new ArrayList<>()).add(skill);
        }
        return map;
    }

    private List<String> requiredSkills(String category) {
        if (!StringUtils.hasText(category)) {
            return List.of();
        }
        return categorySkillMapper.selectList(new LambdaQueryWrapper<CategorySkill>()
                        .eq(CategorySkill::getCategory, category)).stream()
                .map(CategorySkill::getSkillCode).toList();
    }

    private int maxLevel(List<UserSkill> skills, List<String> required) {
        return skills.stream()
                .filter(s -> required.isEmpty() || required.contains(s.getSkillCode()))
                .mapToInt(s -> s.getLevel() == null ? 0 : s.getLevel())
                .max().orElse(0);
    }

    private String displayName(User user) {
        return StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
    }
}
