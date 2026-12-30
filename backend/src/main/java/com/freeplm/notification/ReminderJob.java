package com.freeplm.notification;

import com.freeplm.common.BusinessDate;
import com.freeplm.notification.NotificationChannel.Notification;
import com.freeplm.notification.ReminderSource.Reminder;
import java.time.LocalDate;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 逾期提醒。8 點起每小時檢查，當天已提醒過的不再提醒；系統若在 8 點停機，恢復後仍會補上。 */
@Component
public class ReminderJob {

    private final List<ReminderSource> sources;
    private final NotificationService notifications;

    ReminderJob(List<ReminderSource> sources, NotificationService notifications) {
        this.sources = sources;
        this.notifications = notifications;
    }

    @Scheduled(cron = "0 0 8-23 * * *", zone = "Asia/Taipei")
    @Transactional
    public void run() {
        LocalDate today = BusinessDate.today();
        for (ReminderSource source : sources) {
            for (Reminder r : source.findOverdue(today)) {
                notifications.sendOnce(new Notification(r.recipientId(), NotificationType.WORK_OVERDUE, "FORM", r.formId(), r.message()),
                        r.item() + ":" + r.recipientId() + ":" + today);
            }
        }
    }
}
