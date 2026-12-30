package com.freeplm.notification;

public enum NotificationType {
    STORAGE_NEARLY_FULL,
    APPROVAL_PENDING, ADOPTION_PENDING, FORM_APPROVED, FORM_RETURNED, FORM_REJECTED,
    PHASE_CHANGED,
    /** 程式關卡異常，需由管理員處理。 */
    PROGRAM_FAILED,
    /** 單據事件的外部呼叫失敗，需由管理員處理。 */
    DELIVERY_FAILED
}
