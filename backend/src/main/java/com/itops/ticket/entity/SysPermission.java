package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 权限点字典：前后端共用同一套编码（如 ticket:assign） */
@Data
@TableName("sys_permission")
public class SysPermission {

    @TableId
    private String code;

    private String name;

    private String module;

    private String description;
}
