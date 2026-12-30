package com.freeplm.notification;

/**
 * 站內通知以外的傳送管道，例如日後的 Email。第一版沒有實作。
 * 在業務資料與站內通知都已儲存後呼叫，失敗只記錄，不影響原本的操作。
 */
public interface NotificationChannel {

    /** subjectType 與 subjectId 為點選後開啟的資料。 */
    record Notification(long recipientId, NotificationType type, String subjectType, Long subjectId, String message) {
    }

    void send(Notification notification);
}
