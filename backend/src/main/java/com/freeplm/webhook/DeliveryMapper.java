package com.freeplm.webhook;

import com.freeplm.form.FormConfig.ActionEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface DeliveryMapper {

    enum DeliveryStatus {
        PENDING, RETRYING, SUCCEEDED, FAILED
    }

    record DeliveryRow(long id, UUID eventId, long formId, String formNumber, String title, long endpointId, String endpointName,
            ActionEvent event, DeliveryStatus status, int attempts, Integer responseCode, String lastError, Instant nextAttemptAt,
            Instant createdAt, Instant finishedAt) {
    }

    /** 所有條件皆可省略。keyword 為單據編號或識別碼的一部分。 */
    record DeliveryFilter(DeliveryStatus status, Long endpointId, String keyword) {
    }

    String COLUMNS = """
            SELECT d.id, d.event_id, d.form_id, f.form_number, f.title, d.endpoint_id, e.name AS endpoint_name, d.event, d.status,
                   d.attempts, d.response_code, d.last_error, d.next_attempt_at, d.created_at, d.finished_at
            """;
    String FROM = " FROM webhook_delivery d JOIN form f ON f.id = d.form_id JOIN webhook_endpoint e ON e.id = d.endpoint_id ";
    String WHERE = """
            <where>
              <if test="f.status != null">AND d.status = #{f.status}</if>
              <if test="f.endpointId != null">AND d.endpoint_id = #{f.endpointId}</if>
              <if test="f.keyword != null and f.keyword != ''">
                AND (strpos(f.form_number, upper(#{f.keyword})) > 0 OR strpos(d.event_id::text, lower(#{f.keyword})) > 0)
              </if>
            </where>
            """;

    @Insert("""
            INSERT INTO webhook_delivery (event_id, form_id, endpoint_id, event, payload)
            VALUES (#{eventId}, #{formId}, #{endpointId}, #{event}, #{payload})
            """)
    void insert(@Param("eventId") UUID eventId, @Param("formId") long formId, @Param("endpointId") long endpointId,
            @Param("event") ActionEvent event, @Param("payload") JsonNode payload);

    @Select("<script>" + COLUMNS + FROM + WHERE + " ORDER BY d.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<DeliveryRow> search(@Param("f") DeliveryFilter filter, @Param("limit") int limit, @Param("offset") int offset);

    @Select("<script>SELECT count(*)" + FROM + WHERE + "</script>")
    long count(@Param("f") DeliveryFilter filter);

    @Select(COLUMNS + FROM + "WHERE d.id = #{id}")
    DeliveryRow find(@Param("id") long id);

    @Select("SELECT payload FROM webhook_delivery WHERE id = #{id}")
    JsonNode findPayload(@Param("id") long id);

    /** 取出一筆到期的呼叫。送出期間將下次時間延後，中斷後由其他執行緒接續。 */
    @Select(affectData = true, value = """
            UPDATE webhook_delivery SET attempts = attempts + 1, next_attempt_at = now() + interval '2 minutes'
            WHERE id = (SELECT id FROM webhook_delivery WHERE status IN ('PENDING', 'RETRYING') AND next_attempt_at <= now()
                        ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED)
            RETURNING id
            """)
    Long claim();

    @Update("""
            UPDATE webhook_delivery SET status = 'SUCCEEDED', response_code = #{code}, last_error = NULL, next_attempt_at = NULL,
                   finished_at = now() WHERE id = #{id}
            """)
    void succeed(@Param("id") long id, @Param("code") int responseCode);

    @Update("""
            UPDATE webhook_delivery SET status = 'RETRYING', response_code = #{code,jdbcType=INTEGER}, last_error = #{error},
                   next_attempt_at = now() + #{delayMillis} * interval '1 millisecond' WHERE id = #{id}
            """)
    void retry(@Param("id") long id, @Param("code") Integer responseCode, @Param("error") String error,
            @Param("delayMillis") long delayMillis);

    @Update("""
            UPDATE webhook_delivery SET status = 'FAILED', response_code = #{code,jdbcType=INTEGER}, last_error = #{error},
                   next_attempt_at = NULL, finished_at = now() WHERE id = #{id}
            """)
    void fail(@Param("id") long id, @Param("code") Integer responseCode, @Param("error") String error);

    /** 只有已經結束的呼叫可以重送；識別碼與內容不變。 */
    @Update("""
            UPDATE webhook_delivery SET status = 'PENDING', attempts = 0, next_attempt_at = now(), response_code = NULL,
                   last_error = NULL, finished_at = NULL
            WHERE id = #{id} AND status IN ('SUCCEEDED', 'FAILED')
            """)
    int resend(@Param("id") long id);
}
