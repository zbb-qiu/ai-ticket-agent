package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 问题单（ITIL Problem）：多张重复事件工单的根因载体 */
@Data
@TableName("problem")
public class Problem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;

    private String title;

    private String description;

    /** 0低 1中 2高 3紧急 */
    private Integer priority;

    private String category;

    /** 0新建 1分析中 2已解决 3已关闭 */
    private Integer status;

    private String rootCause;

    private String workaround;

    private Integer isKnownError;

    private Long assigneeId;

    private Long creatorId;

    private LocalDateTime resolvedTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
