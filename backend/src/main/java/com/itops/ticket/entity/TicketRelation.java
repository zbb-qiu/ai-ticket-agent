package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ticket_relation")
public class TicketRelation {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    private Long relatedTicketId;

    /** 0 关联 / 1 重复 / 2 被阻塞 */
    private Integer relationType;

    private LocalDateTime createTime;
}
