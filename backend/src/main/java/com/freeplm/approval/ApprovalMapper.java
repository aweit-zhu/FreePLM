package com.freeplm.approval;

import com.freeplm.approval.Flow.Mode;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.Flow.WaitMode;
import com.freeplm.integration.ProgramResult;
import com.freeplm.lifecycle.TeamSubject;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface ApprovalMapper {

    enum RoundStatus {
        IN_PROGRESS, APPROVED, RETURNED, REJECTED, WITHDRAWN
    }

    /** STOPPED 為因退回、否決或撤回而沒有完成。 */
    enum StepStatus {
        WAITING, ACTIVE, PASSED, SKIPPED, ERROR, STOPPED
    }

    enum TaskStatus {
        WAITING, PENDING, APPROVED, RETURNED, REJECTED, CANCELLED, REASSIGNED
    }

    enum CallStatus {
        PENDING, RETRYING, WAITING, SUCCEEDED, FAILED, EXPIRED;

        boolean open() {
            return this == PENDING || this == RETRYING || this == WAITING;
        }
    }

    record Round(long id, long formId, int roundNo, long applicantId, String applicantName, RoundStatus status, int currentStepNo,
            Instant submittedAt, Instant finishedAt) {
    }

    record StepRow(long id, long instanceId, int stepNo, String stepKey, String name, StepKind kind, Mode mode, String handlerCode,
            Long endpointId, WaitMode waitMode, int dueDays, JsonNode condition, StepStatus status, String note, Instant startedAt,
            Instant finishedAt) {
    }

    record TaskRow(long id, long stepId, long assigneeId, String assigneeName, boolean assigneeActive, TaskStatus status,
            Long actedBy, String actedByName, Instant actedAt, String comment, Long reassignedFromId, String reassignReason) {
    }

    record CallRow(long id, long stepId, UUID correlationId, JsonNode request, CallStatus status, ProgramResult result, String message,
            JsonNode output, int attempts, Instant deadlineAt, Instant respondedAt, String resolvedByName, String resolveReason,
            String lastError, Instant createdAt) {
    }

    /** 簽核任務、關卡或程式呼叫所屬的單據。 */
    record Owner(long formId, long instanceId, long stepId) {
    }

    record PendingRow(long taskId, long formId, String formNumber, String title, String typeName, String ownerName, String stepName,
            long assigneeId, String assigneeName, Instant startedAt, LocalDate dueDate) {
    }

    record ErrorRow(long stepId, long formId, String formNumber, String title, String typeName, String ownerName, String stepName,
            String note) {
    }

    record WorkRow(String formNumber, String title, String stepName) {
    }

    // ---- 送簽 ----

    @Select(affectData = true, value = """
            INSERT INTO approval_instance (form_id, template_id, round_no, applicant_id)
            SELECT #{formId}, #{templateId}, COALESCE(max(round_no), 0) + 1, #{applicantId}
            FROM approval_instance WHERE form_id = #{formId}
            RETURNING id
            """)
    long insertRound(@Param("formId") long formId, @Param("templateId") long templateId, @Param("applicantId") long applicantId);

    @Select(affectData = true, value = """
            INSERT INTO approval_step (instance_id, step_no, step_key, name, kind, mode, handler_code, endpoint_id, wait_mode,
                                       due_days, condition)
            VALUES (#{instanceId}, #{no}, #{s.key}, #{s.name}, #{s.kind}, #{s.mode,jdbcType=VARCHAR},
                    #{s.handler,jdbcType=VARCHAR}, #{s.endpointId,jdbcType=BIGINT}, #{s.waitMode,jdbcType=VARCHAR},
                    #{s.dueDays}, #{condition,jdbcType=OTHER})
            RETURNING id
            """)
    long insertStep(@Param("instanceId") long instanceId, @Param("no") int no, @Param("s") Step step,
            @Param("condition") JsonNode condition);

    @Insert("INSERT INTO approval_task (step_id, assignee_id) VALUES (#{stepId}, #{assigneeId})")
    void insertTask(@Param("stepId") long stepId, @Param("assigneeId") long assigneeId);

    // ---- 讀取 ----

    String ROUND = """
            SELECT i.id, i.form_id, i.round_no, i.applicant_id, u.display_name AS applicant_name, i.status, i.current_step_no,
                   i.submitted_at, i.finished_at
            FROM approval_instance i JOIN app_user u ON u.id = i.applicant_id
            """;
    String STEP = """
            SELECT id, instance_id, step_no, step_key, name, kind, mode, handler_code, endpoint_id, wait_mode, due_days, condition,
                   status, note, started_at, finished_at FROM approval_step
            """;
    String TASK = """
            SELECT t.id, t.step_id, t.assignee_id, a.display_name AS assignee_name, a.active AS assignee_active, t.status, t.acted_by,
                   b.display_name AS acted_by_name, t.acted_at, t.comment, t.reassigned_from_id, t.reassign_reason
            FROM approval_task t JOIN app_user a ON a.id = t.assignee_id LEFT JOIN app_user b ON b.id = t.acted_by
            """;
    String CALL = """
            SELECT c.id, c.step_id, c.correlation_id, c.request, c.status, c.result, c.message, c.output, c.attempts, c.deadline_at,
                   c.responded_at, u.display_name AS resolved_by_name, c.resolve_reason, c.last_error, c.created_at
            FROM program_call c LEFT JOIN app_user u ON u.id = c.resolved_by
            """;

    @Select(ROUND + "WHERE i.form_id = #{formId} ORDER BY i.round_no DESC")
    List<Round> findRounds(@Param("formId") long formId);

    @Select(ROUND + "WHERE i.form_id = #{formId} AND i.status = 'IN_PROGRESS'")
    Round findOpenRound(@Param("formId") long formId);

    @Select(STEP + "WHERE instance_id = #{id} ORDER BY step_no")
    List<StepRow> findSteps(@Param("id") long instanceId);

    @Select(STEP + "WHERE id = #{id}")
    StepRow findStep(@Param("id") long id);

    @Select(TASK + "WHERE t.step_id = #{stepId} ORDER BY t.id")
    List<TaskRow> findTasks(@Param("stepId") long stepId);

    @Select(TASK + "WHERE t.id = #{id}")
    TaskRow findTask(@Param("id") long id);

    @Select(CALL + "WHERE c.step_id = #{stepId} ORDER BY c.id")
    List<CallRow> findCalls(@Param("stepId") long stepId);

    @Select(CALL + "WHERE c.id = #{id}")
    CallRow findCall(@Param("id") long id);

    @Select("SELECT id FROM program_call WHERE correlation_id = #{id}")
    Long findCallId(@Param("id") UUID correlationId);

    @Select("""
            SELECT i.form_id, i.id AS instance_id, s.id AS step_id FROM approval_task t JOIN approval_step s ON s.id = t.step_id
            JOIN approval_instance i ON i.id = s.instance_id WHERE t.id = #{id}
            """)
    Owner findTaskOwner(@Param("id") long taskId);

    @Select("""
            SELECT i.form_id, i.id AS instance_id, s.id AS step_id FROM approval_step s
            JOIN approval_instance i ON i.id = s.instance_id WHERE s.id = #{id}
            """)
    Owner findStepOwner(@Param("id") long stepId);

    @Select("""
            SELECT i.form_id, i.id AS instance_id, s.id AS step_id FROM program_call c JOIN approval_step s ON s.id = c.step_id
            JOIN approval_instance i ON i.id = s.instance_id WHERE c.id = #{id}
            """)
    Owner findCallOwner(@Param("id") long callId);

    // ---- 推進 ----

    @Update("UPDATE approval_instance SET current_step_no = #{no} WHERE id = #{id}")
    void updateCurrentStep(@Param("id") long instanceId, @Param("no") int stepNo);

    @Update("UPDATE approval_instance SET status = #{status}, finished_at = now() WHERE id = #{id}")
    void finishRound(@Param("id") long instanceId, @Param("status") RoundStatus status);

    @Update("""
            UPDATE approval_step SET status = #{status}, note = #{note,jdbcType=VARCHAR},
                   started_at = CASE WHEN #{status} = 'ACTIVE' THEN now() ELSE started_at END,
                   finished_at = CASE WHEN #{status} IN ('PASSED', 'SKIPPED', 'STOPPED') THEN now() END
            WHERE id = #{id}
            """)
    void updateStep(@Param("id") long stepId, @Param("status") StepStatus status, @Param("note") String note);

    /** 退回、否決或撤回時，結束所有尚未完成的關卡。 */
    @Update("""
            UPDATE approval_step SET status = 'STOPPED', finished_at = now()
            WHERE instance_id = #{id} AND status IN ('WAITING', 'ACTIVE', 'ERROR')
            """)
    void stopSteps(@Param("id") long instanceId);

    @Update("UPDATE approval_task SET status = 'PENDING' WHERE step_id = #{stepId} AND status = 'WAITING'")
    void activateTasks(@Param("stepId") long stepId);

    @Update("""
            UPDATE approval_task SET status = #{status}, acted_by = #{actorId}, acted_at = now(), comment = #{comment,jdbcType=VARCHAR}
            WHERE id = #{id}
            """)
    void decideTask(@Param("id") long taskId, @Param("status") TaskStatus status, @Param("actorId") long actorId,
            @Param("comment") String comment);

    @Update("UPDATE approval_task SET status = 'CANCELLED' WHERE step_id = #{stepId} AND status IN ('WAITING', 'PENDING')")
    void cancelTasksOfStep(@Param("stepId") long stepId);

    @Update("""
            UPDATE approval_task SET status = 'CANCELLED' WHERE status IN ('WAITING', 'PENDING')
              AND step_id IN (SELECT id FROM approval_step WHERE instance_id = #{id})
            """)
    void cancelTasks(@Param("id") long instanceId);

    @Update("""
            UPDATE approval_task SET status = 'REASSIGNED', acted_by = #{actorId}, acted_at = now(), reassign_reason = #{reason}
            WHERE id = #{id}
            """)
    void markReassigned(@Param("id") long taskId, @Param("actorId") long actorId, @Param("reason") String reason);

    @Insert("""
            INSERT INTO approval_task (step_id, assignee_id, status, reassigned_from_id)
            VALUES (#{t.stepId}, #{assigneeId}, #{t.status}, #{t.id})
            """)
    void insertReassigned(@Param("t") TaskRow from, @Param("assigneeId") long assigneeId);

    // ---- 程式呼叫 ----

    @Insert("INSERT INTO program_call (step_id, correlation_id, request) VALUES (#{stepId}, #{callId}, #{request})")
    void insertCall(@Param("stepId") long stepId, @Param("callId") UUID callId, @Param("request") JsonNode request);

    /** 取出一筆到期的呼叫。送出期間將下次時間延後，中斷後由其他執行緒接續。 */
    @Select(affectData = true, value = """
            UPDATE program_call SET attempts = attempts + 1, next_attempt_at = now() + interval '2 minutes'
            WHERE id = (SELECT id FROM program_call WHERE status IN ('PENDING', 'RETRYING') AND next_attempt_at <= now()
                        ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED)
            RETURNING id
            """)
    Long claimCall();

    @Select("SELECT id FROM program_call WHERE status = 'WAITING' AND deadline_at <= now() ORDER BY id")
    List<Long> findOverdueCalls();

    @Update("""
            UPDATE program_call SET status = 'RETRYING', last_error = #{error}, next_attempt_at = now() + #{delayMillis} * interval '1 millisecond'
            WHERE id = #{id}
            """)
    void retryCall(@Param("id") long id, @Param("error") String error, @Param("delayMillis") long delayMillis);

    @Update("""
            UPDATE program_call SET status = 'WAITING', next_attempt_at = NULL, last_error = NULL,
                   deadline_at = now() + #{days} * interval '1 day' WHERE id = #{id}
            """)
    void awaitCallback(@Param("id") long id, @Param("days") int days);

    @Update("""
            UPDATE program_call SET status = 'SUCCEEDED', result = #{result}, message = #{message,jdbcType=VARCHAR}, output = #{output},
                   responded_at = now(), next_attempt_at = NULL, last_error = NULL WHERE id = #{id}
            """)
    void succeedCall(@Param("id") long id, @Param("result") ProgramResult result, @Param("message") String message,
            @Param("output") JsonNode output);

    @Update("UPDATE program_call SET status = 'FAILED', last_error = #{error}, next_attempt_at = NULL WHERE id = #{id}")
    void failCall(@Param("id") long id, @Param("error") String error);

    @Update("UPDATE program_call SET result = #{result}, resolved_by = #{actorId}, resolve_reason = #{reason}, responded_at = now() WHERE id = #{id}")
    void resolveCall(@Param("id") long id, @Param("result") ProgramResult result, @Param("actorId") long actorId,
            @Param("reason") String reason);

    @Update("""
            UPDATE program_call SET status = 'EXPIRED', next_attempt_at = NULL WHERE status IN ('PENDING', 'RETRYING', 'WAITING')
              AND step_id IN (SELECT id FROM approval_step WHERE instance_id = #{id})
            """)
    void expireCalls(@Param("id") long instanceId);

    // ---- 待辦 ----

    String DUE = "(s.started_at AT TIME ZONE 'Asia/Taipei')::date + s.due_days";

    /** 自己與目前代理對象的待簽任務；自己申請的單據不能代簽，因此不列出。 */
    @Select("""
            SELECT t.id AS task_id, f.id AS form_id, f.form_number, f.title, v.name AS type_name, o.display_name AS owner_name,
                   s.name AS step_name, t.assignee_id, a.display_name AS assignee_name, s.started_at, """ + DUE + """
             AS due_date
            FROM approval_task t JOIN approval_step s ON s.id = t.step_id JOIN approval_instance i ON i.id = s.instance_id
            JOIN form f ON f.id = i.form_id JOIN form_type_version v ON v.id = f.type_version_id
            JOIN app_user o ON o.id = f.owner_id JOIN app_user a ON a.id = t.assignee_id
            WHERE t.status = 'PENDING' AND f.owner_id <> #{userId} AND i.applicant_id <> #{userId}
              AND (t.assignee_id = #{userId} OR t.assignee_id IN (SELECT delegator_id FROM approval_delegation
                    WHERE delegate_id = #{userId} AND #{today} BETWEEN start_date AND end_date))
            ORDER BY due_date, t.id
            """)
    List<PendingRow> findPending(@Param("userId") long userId, @Param("today") LocalDate today);

    @Select("""
            SELECT s.id AS step_id, f.id AS form_id, f.form_number, f.title, v.name AS type_name, o.display_name AS owner_name,
                   s.name AS step_name, s.note
            FROM approval_step s JOIN approval_instance i ON i.id = s.instance_id JOIN form f ON f.id = i.form_id
            JOIN form_type_version v ON v.id = f.type_version_id JOIN app_user o ON o.id = f.owner_id
            WHERE s.status = 'ERROR' ORDER BY s.id
            """)
    List<ErrorRow> findErrors();

    /** userId 為需要提醒的人：簽核人或目前的代理人。 */
    record OverdueRow(long taskId, long userId, long formId, String formNumber, String title, String stepName, LocalDate dueDate) {
    }

    /** 超過處理期限的待簽任務。申請人不能代簽，因此不提醒。 */
    @Select("""
            SELECT t.id AS task_id, r.id AS user_id, f.id AS form_id, f.form_number, f.title, s.name AS step_name, """ + DUE + """
             AS due_date
            FROM approval_task t JOIN approval_step s ON s.id = t.step_id JOIN approval_instance i ON i.id = s.instance_id
            JOIN form f ON f.id = i.form_id
            CROSS JOIN LATERAL (SELECT t.assignee_id AS id UNION SELECT delegate_id FROM approval_delegation
                WHERE delegator_id = t.assignee_id AND #{today} BETWEEN start_date AND end_date) r
            JOIN app_user u ON u.id = r.id AND u.active
            WHERE t.status = 'PENDING' AND r.id NOT IN (f.owner_id, i.applicant_id) AND #{today} > """ + DUE + """
             ORDER BY t.id, r.id
            """)
    List<OverdueRow> findOverdue(@Param("today") LocalDate today);

    /** 尚未完成的簽核任務，包含還沒輪到的關卡。 */
    @Select("""
            <script>
            SELECT f.form_number, f.title, s.name AS step_name
            FROM approval_task t JOIN approval_step s ON s.id = t.step_id JOIN approval_instance i ON i.id = s.instance_id
            JOIN form f ON f.id = i.form_id
            WHERE t.assignee_id = #{userId} AND t.status IN ('WAITING', 'PENDING')
            <if test="team != null and team.productId != null">AND f.product_id = #{team.productId}</if>
            <if test="team != null and team.projectId != null">AND f.project_id = #{team.projectId}</if>
            ORDER BY t.id
            </script>
            """)
    List<WorkRow> findWork(@Param("userId") long userId, @Param("team") TeamSubject team);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM approval_task t JOIN approval_step s ON s.id = t.step_id
                JOIN approval_instance i ON i.id = s.instance_id
                WHERE i.form_id = #{formId} AND t.assignee_id = #{userId} AND t.status IN ('WAITING', 'PENDING'))
            """)
    boolean hasOpenTask(@Param("formId") long formId, @Param("userId") long userId);
}
