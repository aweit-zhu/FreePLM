package com.freeplm.notification;

import com.freeplm.common.PageQuery;
import com.freeplm.notification.NotificationChannel.Notification;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 站內通知。查詢與更新一律限定收件人。 */
@Mapper
interface NotificationMapper {

    /** readAt 為 null 代表未讀。 */
    record Item(long id, NotificationType type, String subjectType, Long subjectId, String message, Instant readAt, Instant createdAt) {
    }

    /** key 相同的通知只會寫入一次，重複時回傳 0。 */
    @Insert("""
            INSERT INTO notification (recipient_id, type, subject_type, subject_id, message, dedup_key)
            VALUES (#{n.recipientId}, #{n.type}, #{n.subjectType,jdbcType=VARCHAR}, #{n.subjectId,jdbcType=BIGINT}, #{n.message},
                    #{key,jdbcType=VARCHAR})
            ON CONFLICT (dedup_key) DO NOTHING
            """)
    int insert(@Param("n") Notification notification, @Param("key") String key);

    @Select("""
            SELECT id, type, subject_type, subject_id, message, read_at, created_at FROM notification
            WHERE recipient_id = #{userId} AND (NOT #{unread} OR read_at IS NULL)
            ORDER BY id DESC LIMIT #{page.size} OFFSET #{page.offset}
            """)
    List<Item> find(@Param("userId") long userId, @Param("unread") boolean unread, @Param("page") PageQuery page);

    @Select("SELECT count(*) FROM notification WHERE recipient_id = #{userId} AND (NOT #{unread} OR read_at IS NULL)")
    long count(@Param("userId") long userId, @Param("unread") boolean unread);

    /** 已讀過的通知保留第一次的時間。 */
    @Update("UPDATE notification SET read_at = COALESCE(read_at, now()) WHERE id = #{id} AND recipient_id = #{userId}")
    int markRead(@Param("id") long id, @Param("userId") long userId);

    /** 只處理畫面上看得到的通知，之後才收到的仍為未讀。 */
    @Update("UPDATE notification SET read_at = now() WHERE recipient_id = #{userId} AND read_at IS NULL AND id <= #{upTo}")
    void markAllRead(@Param("userId") long userId, @Param("upTo") long upTo);
}
