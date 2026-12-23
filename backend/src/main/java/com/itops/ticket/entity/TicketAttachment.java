package com.itops.ticket.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("ticket_attachment")
public class TicketAttachment {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ticketId;

    /** 原始文件名（用于下载时的 Content-Disposition） */
    private String fileName;

    /** MinIO 对象路径：{bucket}/{objectName} */
    private String fileUrl;

    private LocalDateTime createTime;
}
