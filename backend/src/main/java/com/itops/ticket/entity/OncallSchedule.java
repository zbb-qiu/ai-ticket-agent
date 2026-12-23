package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("oncall_schedule")
public class OncallSchedule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long deptId;

    private LocalDate startDate;

    private LocalDate endDate;

    private Long primaryUserId;

    private Long backupUserId;

    private String remark;

    private LocalDateTime createTime;
}
