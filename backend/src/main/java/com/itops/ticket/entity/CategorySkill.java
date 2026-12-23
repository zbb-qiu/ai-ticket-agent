package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 工单分类 → 技能映射：智能派单时按分类筛选具备对应技能的工程师 */
@Data
@TableName("category_skill")
public class CategorySkill {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String category;

    private String skillCode;
}
