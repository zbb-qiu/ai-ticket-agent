package com.itops.ticket.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.entity.Department;
import com.itops.ticket.entity.SysPermission;
import com.itops.ticket.entity.SysRole;
import com.itops.ticket.entity.TicketSlaPolicy;
import com.itops.ticket.entity.User;
import com.itops.ticket.enums.Role;
import com.itops.ticket.mapper.DepartmentMapper;
import com.itops.ticket.mapper.SysPermissionMapper;
import com.itops.ticket.mapper.SysRoleMapper;
import com.itops.ticket.mapper.SysRolePermissionMapper;
import com.itops.ticket.mapper.TicketSlaPolicyMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.PermCatalog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动初始化（幂等）：
 * 1) 处理组、角色、权限点、角色权限、SLA 策略等基础数据（空库/测试库自动补齐）；
 * 2) 默认演示账号：admin/admin123、supervisor/supervisor123、engineer/engineer123、employee/employee123。
 * 密码用 BCrypt 在运行期生成，不在 SQL 里硬编码哈希。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private final UserMapper userMapper;
    private final DepartmentMapper departmentMapper;
    private final SysRoleMapper roleMapper;
    private final SysPermissionMapper permissionMapper;
    private final SysRolePermissionMapper rolePermissionMapper;
    private final TicketSlaPolicyMapper slaPolicyMapper;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        Map<String, Long> depts = seedDepartments();
        seedRolesAndPermissions();
        seedSlaPolicies();
        seedUsers(depts);
        fillMissingUserFields();
    }

    private Map<String, Long> seedDepartments() {
        String[][] defs = {
                {"服务台", "一线受理与派单、SLA 监控"},
                {"网络运维组", "VPN、网络、账号权限类问题"},
                {"终端支持组", "电脑、打印机、办公软件类问题"}
        };
        Map<String, Long> result = new LinkedHashMap<>();
        for (String[] def : defs) {
            Department dept = departmentMapper.selectOne(new LambdaQueryWrapper<Department>()
                    .eq(Department::getName, def[0]).last("LIMIT 1"));
            if (dept == null) {
                dept = new Department();
                dept.setName(def[0]);
                dept.setDescription(def[1]);
                dept.setEnabled(1);
                try {
                    departmentMapper.insert(dept);
                } catch (DuplicateKeyException ignored) {
                    dept = departmentMapper.selectOne(new LambdaQueryWrapper<Department>()
                            .eq(Department::getName, def[0]).last("LIMIT 1"));
                }
            }
            if (dept != null) {
                result.put(def[0], dept.getId());
            }
        }
        return result;
    }

    private void seedRolesAndPermissions() {
        Map<String, String[]> roleDefs = new LinkedHashMap<>();
        roleDefs.put("ADMIN", new String[]{Role.nameOf(Role.ADMIN), "用户/角色/知识库/SLA/审计/系统配置", "1"});
        roleDefs.put("SUPERVISOR", new String[]{Role.nameOf(Role.SUPERVISOR), "全部工单、派单/转派、SLA 监控、统计报表、知识库维护", "2"});
        roleDefs.put("ENGINEER", new String[]{Role.nameOf(Role.ENGINEER), "抢单、处理工单、回复与内部备注、AI 助手", "3"});
        roleDefs.put("EMPLOYEE", new String[]{Role.nameOf(Role.EMPLOYEE), "提交工单、查看自己的工单、验收/评价/重开、AI 问答", "4"});
        roleDefs.forEach((code, def) -> {
            if (roleMapper.selectById(code) == null) {
                SysRole role = new SysRole();
                role.setCode(code);
                role.setName(def[0]);
                role.setDescription(def[1]);
                role.setSort(Integer.parseInt(def[2]));
                try {
                    roleMapper.insert(role);
                } catch (DuplicateKeyException ignored) {
                }
            }
        });

        Long permCount = permissionMapper.selectCount(null);
        if (permCount == null || permCount == 0) {
            for (PermCatalog.Perm perm : PermCatalog.ALL) {
                SysPermission entity = new SysPermission();
                entity.setCode(perm.code());
                entity.setName(perm.name());
                entity.setModule(perm.module());
                entity.setDescription(perm.description());
                try {
                    permissionMapper.insert(entity);
                } catch (DuplicateKeyException ignored) {
                }
            }
        }

        PermCatalog.DEFAULT_ROLE_PERMS.forEach((roleCode, perms) -> {
            if (rolePermissionMapper.selectPermsByRole(roleCode).isEmpty()) {
                for (String perm : perms) {
                    try {
                        rolePermissionMapper.insertOne(roleCode, perm);
                    } catch (DuplicateKeyException ignored) {
                    }
                }
            }
        });
    }

    private void seedSlaPolicies() {
        Long count = slaPolicyMapper.selectCount(null);
        if (count != null && count > 0) {
            return;
        }
        Object[][] defs = {
                {"低优先级 SLA", 0, 240, 2880},
                {"中优先级 SLA", 1, 120, 1440},
                {"高优先级 SLA", 2, 30, 480},
                {"紧急 SLA", 3, 15, 240}
        };
        for (Object[] def : defs) {
            TicketSlaPolicy policy = new TicketSlaPolicy();
            policy.setName((String) def[0]);
            policy.setPriority((Integer) def[1]);
            policy.setResponseMinutes((Integer) def[2]);
            policy.setResolveMinutes((Integer) def[3]);
            policy.setEnabled(1);
            slaPolicyMapper.insert(policy);
        }
    }

    private void seedUsers(Map<String, Long> depts) {
        Long serviceDesk = depts.getOrDefault("服务台", 1L);
        Long networkDept = depts.getOrDefault("网络运维组", serviceDesk);
        createIfAbsent("admin", "admin123", Role.ADMIN, serviceDesk, "系统管理员");
        createIfAbsent("supervisor", "supervisor123", Role.SUPERVISOR, serviceDesk, "服务台主管");
        createIfAbsent("engineer", "engineer123", Role.ENGINEER, networkDept, "网络工程师");
        createIfAbsent("employee", "employee123", Role.EMPLOYEE, serviceDesk, "普通员工");
    }

    /** 兼容 v1 存量用户：补齐 dept_id / enabled / nickname */
    private void fillMissingUserFields() {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                .isNull(User::getDeptId).or().isNull(User::getEnabled));
        for (User user : users) {
            LambdaUpdateWrapper<User> update = new LambdaUpdateWrapper<User>().eq(User::getId, user.getId());
            if (user.getDeptId() == null) {
                update.set(User::getDeptId, Integer.valueOf(Role.ENGINEER).equals(user.getRole())
                        ? findDeptId("网络运维组") : findDeptId("服务台"));
            }
            if (user.getEnabled() == null) {
                update.set(User::getEnabled, 1);
            }
            userMapper.update(null, update);
        }
    }

    private Long findDeptId(String name) {
        Department dept = departmentMapper.selectOne(new LambdaQueryWrapper<Department>()
                .eq(Department::getName, name).last("LIMIT 1"));
        return dept == null ? null : dept.getId();
    }

    private void createIfAbsent(String username, String rawPassword, int role, Long deptId, String nickname) {
        Long count = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
        if (count != null && count > 0) {
            return;
        }
        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setRole(role);
        user.setDeptId(deptId);
        user.setNickname(nickname);
        user.setEnabled(1);
        try {
            userMapper.insert(user);
            log.info("默认账号已创建: username={}, role={}", username, Role.nameOf(role));
        } catch (DuplicateKeyException ignored) {
            // 多实例同时启动时由 uk_username 兜底，忽略即可
        }
    }
}
