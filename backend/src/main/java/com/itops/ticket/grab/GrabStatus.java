package com.itops.ticket.grab;

/**
 * 抢单状态缓存（Redis Hash ticket:status:{id}）的投影。
 */
public record GrabStatus(int status, Long handlerId) {
}
