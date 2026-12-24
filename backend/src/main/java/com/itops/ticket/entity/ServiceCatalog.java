package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 服务目录项：员工选目录提单，formSchema 描述动态表单字段 */
@Data
@TableName("service_catalog")
public class ServiceCatalog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String category;

    private String description;

    /** 动态表单字段定义（JSON 数组） */
    private String formSchema;

    private Integer defaultPriority;

    private Long defaultGroupId;

    /** 绑定的审批模板ID（bizType=SERVICE_REQUEST），空表示无需审批 */
    private Long approvalTemplateId;

    private Integer enabled;

    private Integer sort;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
