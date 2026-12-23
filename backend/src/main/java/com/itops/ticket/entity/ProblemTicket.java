package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 问题单与事件工单的多对多关联 */
@Data
@TableName("problem_ticket")
public class ProblemTicket {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long problemId;

    private Long ticketId;

    private LocalDateTime createTime;
}
