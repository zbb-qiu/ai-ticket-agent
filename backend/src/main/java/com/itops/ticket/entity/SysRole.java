package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 角色字典：code 与 Role.codeOf 一致（ADMIN/SUPERVISOR/ENGINEER/EMPLOYEE） */
@Data
@TableName("sys_role")
public class SysRole {

    @TableId
    private String code;

    private String name;

    private String description;

    private Integer sort;
}
