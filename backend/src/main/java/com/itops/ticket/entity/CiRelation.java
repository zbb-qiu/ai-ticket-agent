package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 配置项关系：source 依赖/部署在/连接到 target */
@Data
@TableName("ci_relation")
public class CiRelation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sourceCiId;

    private Long targetCiId;

    /** 0依赖 1部署于 2连接 3属于 */
    private Integer relationType;

    private LocalDateTime createTime;
}
