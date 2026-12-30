package com.freeplm.notification;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Component;

/** 站內通知，與業務資料在同一交易寫入。 */
@Component
class InboxChannel implements NotificationChannel {

    @Mapper
    interface InboxMapper {
        @Insert("""
                INSERT INTO notification (recipient_id, type, subject_type, subject_id, message)
                VALUES (#{n.recipientId}, #{n.type}, #{n.subjectType}, #{n.subjectId}, #{n.message})
                """)
        void insert(@Param("n") Notification notification);
    }

    private final InboxMapper mapper;

    InboxChannel(InboxMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void send(Notification notification) {
        mapper.insert(notification);
    }
}
