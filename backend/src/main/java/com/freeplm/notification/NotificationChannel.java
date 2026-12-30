package com.freeplm.notification;

/** 通知的傳送管道。第一版只有站內通知，Email 等管道日後以此擴充。 */
public interface NotificationChannel {

    /** subjectType 與 subjectId 為點選後開啟的資料。 */
    record Notification(long recipientId, NotificationType type, String subjectType, Long subjectId, String message) {
    }

    void send(Notification notification);
}
