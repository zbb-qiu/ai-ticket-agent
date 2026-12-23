package com.itops.ticket.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum TicketStatus {

    PENDING(0, "待处理"),
    PROCESSING(1, "处理中"),
    WAITING_ACCEPT(2, "待验收"),
    RESOLVED(3, "已解决"),
    CLOSED(4, "已关闭");

    private final int code;
    private final String desc;

    public static TicketStatus fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (TicketStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        return null;
    }

    public static String descOf(Integer code) {
        TicketStatus status = fromCode(code);
        return status == null ? "未知" : status.desc;
    }
}
