package com.itops.ticket.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 角色-权限关联没有自增主键，直接用注解 SQL 维护 */
public interface SysRolePermissionMapper {

    @Select("SELECT perm_code FROM sys_role_permission WHERE role_code = #{roleCode}")
    List<String> selectPermsByRole(@Param("roleCode") String roleCode);

    @Select("SELECT role_code, perm_code FROM sys_role_permission")
    List<java.util.Map<String, Object>> selectAll();

    @Insert("INSERT IGNORE INTO sys_role_permission (role_code, perm_code) VALUES (#{roleCode}, #{permCode})")
    int insertOne(@Param("roleCode") String roleCode, @Param("permCode") String permCode);

    @Delete("DELETE FROM sys_role_permission WHERE role_code = #{roleCode}")
    int deleteByRole(@Param("roleCode") String roleCode);
}
