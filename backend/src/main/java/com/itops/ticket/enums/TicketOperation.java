package com.itops.ticket.enums;

import java.util.Map;

/**
 * 处理记录的操作类型常量。
 * v2 起取消 (ticket_id, operation) 唯一约束（重开/驳回后同一操作可再次发生），
 * 抢单消息幂等由「条件更新 + 状态判断」保证。
 */
public final class TicketOperation {

    public static final String CREATE = "CREATE";
    public static final String ASSIGN = "ASSIGN";
    public static final String TRANSFER = "TRANSFER";
    public static final String GRAB = "GRAB";
    public static final String RESOLVE = "RESOLVE";
    public static final String ACCEPT = "ACCEPT";
    public static final String REJECT = "REJECT";
    public static final String CLOSE = "CLOSE";
    public static final String CANCEL = "CANCEL";
    public static final String REOPEN = "REOPEN";
    public static final String RATE = "RATE";
    /** v3.1：关联 / 取消关联 / 合并 / 子任务 */
    public static final String LINK = "LINK";
    public static final String UNLINK = "UNLINK";
    public static final String MERGE = "MERGE";
    public static final String SUBTASK = "SUBTASK";
    /** v3.2：服务目录提单发起审批 */
    public static final String SUBMIT_APPROVAL = "SUBMIT_APPROVAL";

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(CREATE, "创建工单"),
            Map.entry(ASSIGN, "指派"),
            Map.entry(TRANSFER, "转派"),
            Map.entry(GRAB, "抢单"),
            Map.entry(RESOLVE, "提交解决"),
            Map.entry(ACCEPT, "验收通过"),
            Map.entry(REJECT, "验收驳回"),
            Map.entry(CLOSE, "关闭"),
            Map.entry(CANCEL, "取消工单"),
            Map.entry(REOPEN, "重开"),
            Map.entry(RATE, "满意度评价"),
            Map.entry(LINK, "关联工单"),
            Map.entry(UNLINK, "取消关联"),
            Map.entry(MERGE, "合并工单"),
            Map.entry(SUBTASK, "创建子任务"),
            Map.entry(SUBMIT_APPROVAL, "提交审批")
    );

    private TicketOperation() {
    }

    public static String labelOf(String operation) {
        return LABELS.getOrDefault(operation, operation);
    }
}
