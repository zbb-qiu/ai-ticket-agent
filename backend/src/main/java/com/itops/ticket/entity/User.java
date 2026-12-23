package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("`user`")
public class User {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    /** BCrypt 哈希，任何接口都不允许把它序列化出去 */
    @JsonIgnore
    private String password;

    /** 0 系统管理员 / 1 服务台主管 / 2 工程师 / 3 普通员工 */
    private Integer role;

    /** 所属处理组（department.id） */
    private Long deptId;

    private String nickname;

    /** 1 启用 / 0 停用（停用后不可登录） */
    private Integer enabled;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
