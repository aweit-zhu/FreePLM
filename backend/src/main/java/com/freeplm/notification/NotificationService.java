package com.freeplm.notification;

import com.freeplm.notification.NotificationChannel.Notification;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 建立通知，由所有管道傳送。 */
@Service
public class NotificationService {

    private final List<NotificationChannel> channels;

    NotificationService(List<NotificationChannel> channels) {
        this.channels = channels;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void send(Collection<Long> recipients, NotificationType type, String subjectType, Long subjectId, String message) {
        for (long recipient : recipients) {
            Notification n = new Notification(recipient, type, subjectType, subjectId, message);
            channels.forEach(c -> c.send(n));
        }
    }
}
