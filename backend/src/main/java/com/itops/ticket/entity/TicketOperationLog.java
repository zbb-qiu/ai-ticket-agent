package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ticket_operation_log")
public class TicketOperationLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    private Long operatorId;

    /** CREATE / ASSIGN / GRAB / RESOLVE / CLOSE */
    private String operation;

    private String remark;

    private LocalDateTime createTime;
}
