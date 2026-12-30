package com.freeplm.notification;

public enum NotificationType {
    STORAGE_NEARLY_FULL,
    APPROVAL_PENDING, ADOPTION_PENDING, FORM_APPROVED, FORM_RETURNED, FORM_REJECTED, FORM_RELEASED, FORM_COMMENTED,
    PHASE_CHANGED,
    /** ECN 的執行項目，發行後才需要執行。 */
    TASK_ASSIGNED,
    /** 自己的出庫被研發主管強制取消。 */
    CHECKOUT_CANCELLED,
    /** 待簽、採用確認或執行項目超過期限。 */
    WORK_OVERDUE,
    /** 程式關卡異常，需由管理員處理。 */
    PROGRAM_FAILED,
    /** 單據事件的外部呼叫失敗，需由管理員處理。 */
    DELIVERY_FAILED
}
