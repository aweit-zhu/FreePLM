package com.freeplm.notification;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/** 每次都傳送失敗的管道，用來確認其他管道失敗時不影響站內通知與原本的操作。 */
@Component
class BrokenChannel implements NotificationChannel {

    final List<Notification> received = new CopyOnWriteArrayList<>();

    @Override
    public void send(Notification notification) {
        received.add(notification);
        throw new IllegalStateException("測試用的傳送失敗");
    }
}
