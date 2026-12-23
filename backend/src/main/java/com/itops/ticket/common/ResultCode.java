package com.itops.ticket.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum ResultCode {

    SUCCESS(0, "success"),

    BAD_REQUEST(40000, "请求参数错误"),
    TICKET_STATUS_INVALID(40001, "工单状态流转不合法"),
    TICKET_ALREADY_GRABBED(40002, "工单已被抢走或不可抢"),

    UNAUTHORIZED(40100, "未登录或登录已过期"),
    INVALID_CREDENTIALS(40101, "用户名或密码错误"),

    FORBIDDEN(40300, "无权限执行该操作"),

    NOT_FOUND(40400, "资源不存在"),
    TICKET_NOT_FOUND(40401, "工单不存在"),

    CONFLICT(40900, "资源冲突"),
    USERNAME_EXISTS(40901, "用户名已存在"),
    GRAB_DUPLICATE(40902, "请勿重复提交"),
    GRAB_BUSY(40903, "抢单火爆，请稍后重试"),

    INTERNAL_ERROR(50000, "系统内部错误"),
    GRAB_FAILED(50001, "抢单失败，请稍后重试"),

    AI_SERVICE_ERROR(50200, "AI 服务暂不可用");

    private final int code;
    private final String message;
}
