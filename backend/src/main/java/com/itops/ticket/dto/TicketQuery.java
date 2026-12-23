package com.itops.ticket.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TicketQuery {

    @Min(value = 1, message = "page 最小为 1")
    private long page = 1;

    @Min(value = 1, message = "size 最小为 1")
    @Max(value = 100, message = "size 最大为 100")
    private long size = 10;

    private Integer status;

    private Integer priority;

    private String category;

    private Long groupId;

    private Long handlerId;

    private Integer slaStatus;

    /**
     * 数据范围：mine=我创建的/我处理的；group=本组；all=全部；pool=抢单池（待处理且本组或未分组）
     * 不传时按角色自动决定（管理员/主管=all，工程师=group，员工=mine）
     */
    private String scope;

    /** 标题前缀匹配，避免 like '%x%' 导致索引失效 */
    @Size(max = 100, message = "关键词长度不能超过 100")
    private String keyword;
}
