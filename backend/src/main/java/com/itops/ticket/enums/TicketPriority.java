package com.itops.ticket.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum TicketPriority {

    LOW(0, "低"),
    MEDIUM(1, "中"),
    HIGH(2, "高"),
    URGENT(3, "紧急");

    private final int code;
    private final String desc;

    public static TicketPriority fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (TicketPriority priority : values()) {
            if (priority.code == code) {
                return priority;
            }
        }
        return null;
    }

    public static String descOf(Integer code) {
        TicketPriority priority = fromCode(code);
        return priority == null ? "未知" : priority.desc;
    }
}
