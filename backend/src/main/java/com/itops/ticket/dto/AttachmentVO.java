package com.itops.ticket.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 附件信息。需要无参构造 + setter 以便作为工单详情缓存 JSON 的一部分被 Jackson 反序列化。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AttachmentVO {

    private Long id;
    private Long ticketId;
    private String fileName;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
}
