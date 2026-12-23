package com.itops.ticket.approval;

/**
 * 审批结果回调 SPI：审批引擎只负责实例/任务/留痕，业务状态由实现方推进，避免审批模块反向依赖业务模块。
 */
public interface ApprovalCallback {

    /** 业务类型：CHANGE / SERVICE_REQUEST */
    String bizType();

    void onApproved(Long bizId);

    void onRejected(Long bizId);

    void onWithdrawn(Long bizId);
}
