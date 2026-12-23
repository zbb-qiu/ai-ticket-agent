package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** CMDB 配置项 */
@Data
@TableName("ci_item")
public class CiItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String ciCode;

    private String name;

    /** SERVER/NETWORK/APP/DB/ENDPOINT/OTHER */
    private String ciType;

    /** 0生产 1测试 2办公 */
    private Integer env;

    /** 0在用 1维护中 2已下线 */
    private Integer status;

    private Long ownerId;

    private Long deptId;

    private String location;

    private String ip;

    private String spec;

    private String description;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
