package com.freeplm.notification;

import com.freeplm.common.ApiException;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.notification.NotificationChannel.Notification;
import com.freeplm.notification.NotificationMapper.Item;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 建立與讀取通知。站內通知與業務資料在同一交易寫入，其他管道於交易完成後傳送。 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationMapper mapper;
    private final ObjectProvider<NotificationChannel> channels;

    NotificationService(NotificationMapper mapper, ObjectProvider<NotificationChannel> channels) {
        this.mapper = mapper;
        this.channels = channels;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void send(Collection<Long> recipients, NotificationType type, String subjectType, Long subjectId, String message) {
        recipients.forEach(r -> deliver(new Notification(r, type, subjectType, subjectId, message), null));
    }

    /** key 相同的通知只會送出一次。 */
    @Transactional(propagation = Propagation.MANDATORY)
    void sendOnce(Notification notification, String key) {
        deliver(notification, key);
    }

    private void deliver(Notification n, String key) {
        List<NotificationChannel> others = channels.stream().toList();
        if (mapper.insert(n, key) == 0 || others.isEmpty()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                others.forEach(c -> trySend(c, n));
            }
        });
    }

    private static void trySend(NotificationChannel channel, Notification n) {
        try {
            channel.send(n);
        } catch (RuntimeException e) {
            log.warn("通知無法以 {} 傳送：{}", channel.getClass().getSimpleName(), e.toString());
        }
    }

    // ---- 自己的通知 ----

    @Transactional(readOnly = true)
    public PageResult<Item> find(long userId, boolean unread, PageQuery page) {
        return PageResult.of(mapper.find(userId, unread, page), mapper.count(userId, unread), page);
    }

    public long countUnread(long userId) {
        return mapper.count(userId, true);
    }

    @Transactional
    public void markRead(long id, long userId) {
        if (mapper.markRead(id, userId) == 0) {
            throw ApiException.notFound("通知");
        }
    }

    @Transactional
    public void markAllRead(long userId, long upTo) {
        mapper.markAllRead(userId, upTo);
    }
}
