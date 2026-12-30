package com.freeplm.ecn;

import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.version.VersionKind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** ECN 的來源 ECR 與執行項目。 */
@Mapper
interface EcnMapper {

    record EcrRef(long id, String formNumber, String title, String urgency) {
    }

    /** ECR 的受影響項目中，尚未加入 ECN 的項目。ecrs 為提出它的 ECR 編號，note 為 ECR 上的說明。 */
    record Suggestion(VersionKind kind, long subjectId, String number, String name, String ecrs, String note) {
    }

    record Task(long id, String description, long assigneeId, String assigneeName, boolean assigneeActive, LocalDate dueDate,
            Instant completedAt, String result) {
    }

    record WorkRow(String formNumber, String description) {
    }

    record AssignedRow(long formId, String formNumber, String title, String description, LocalDate dueDate, Instant createdAt) {
    }

    record OverdueRow(long taskId, long assigneeId, long formId, String formNumber, String description, LocalDate dueDate) {
    }

    // ---- 來源 ECR ----

    String ECR = "SELECT f.id, f.form_number, f.title, e.urgency FROM ecr e JOIN form f ON f.id = e.form_id ";

    @Select(ECR + "WHERE e.ecn_id = #{id} ORDER BY f.id")
    List<EcrRef> findEcrs(@Param("id") long ecnId);

    /** 已核准且尚未納入 ECN 的 ECR。 */
    @Select(ECR + """
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE s.category = 'APPROVED' AND e.ecn_id IS NULL
              AND (strpos(lower(f.form_number), lower(#{keyword})) > 0 OR strpos(lower(f.title), lower(#{keyword})) > 0)
            ORDER BY f.id DESC LIMIT 20
            """)
    List<EcrRef> findCandidates(@Param("keyword") String keyword);

    @Select("""
            SELECT CASE WHEN i.part_id IS NOT NULL THEN 'PART' WHEN i.bom_id IS NOT NULL THEN 'BOM' ELSE 'DOCUMENT' END AS kind,
                   COALESCE(i.part_id, i.bom_id, i.document_id) AS subject_id,
                   COALESCE(p.part_number, d.document_number) AS number, COALESCE(pr.name, dr.name) AS name,
                   string_agg(f.form_number, '、' ORDER BY f.id) AS ecrs,
                   COALESCE(string_agg(NULLIF(i.note, ''), E'\\n' ORDER BY f.id), '') AS note
            FROM ecr e JOIN form f ON f.id = e.form_id JOIN ecr_item i ON i.ecr_id = e.form_id
            LEFT JOIN bom b ON b.id = i.bom_id LEFT JOIN part p ON p.id = COALESCE(i.part_id, b.part_id)
            LEFT JOIN document d ON d.id = i.document_id
            LEFT JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) pr ON true
            LEFT JOIN LATERAL (SELECT name FROM document_revision WHERE document_id = d.id ORDER BY rev_seq DESC LIMIT 1) dr
                ON true
            WHERE e.ecn_id = #{id} AND NOT EXISTS (SELECT 1 FROM form_item x WHERE x.form_id = #{id}
                AND (x.part_id = i.part_id OR x.bom_id = i.bom_id OR x.document_id = i.document_id))
            GROUP BY i.part_id, i.bom_id, i.document_id, p.part_number, d.document_number, pr.name, dr.name
            ORDER BY min(i.id)
            """)
    List<Suggestion> findSuggestions(@Param("id") long ecnId);

    // ---- 執行項目 ----

    @Select("""
            SELECT t.id, t.description, t.assignee_id, u.display_name AS assignee_name, u.active AS assignee_active, t.due_date,
                   t.completed_at, t.result
            FROM ecn_task t JOIN app_user u ON u.id = t.assignee_id WHERE t.ecn_id = #{id} ORDER BY t.due_date, t.id
            """)
    List<Task> findTasks(@Param("id") long ecnId);

    @Insert("INSERT INTO ecn_task (ecn_id, description, assignee_id, due_date) VALUES (#{id}, #{description}, #{assigneeId}, #{dueDate})")
    void insertTask(@Param("id") long ecnId, @Param("description") String description, @Param("assigneeId") long assigneeId,
            @Param("dueDate") LocalDate dueDate);

    @Update("UPDATE ecn_task SET description = #{description}, assignee_id = #{assigneeId}, due_date = #{dueDate} WHERE id = #{id}")
    void updateTask(@Param("id") long taskId, @Param("description") String description, @Param("assigneeId") long assigneeId,
            @Param("dueDate") LocalDate dueDate);

    @Delete("DELETE FROM ecn_task WHERE id = #{id}")
    void deleteTask(@Param("id") long taskId);

    @Update("UPDATE ecn_task SET completed_at = now(), result = #{result} WHERE id = #{id}")
    void completeTask(@Param("id") long taskId, @Param("result") String result);

    @Select("SELECT EXISTS (SELECT 1 FROM app_user WHERE id = #{id} AND active)")
    boolean isActiveUser(@Param("id") long userId);

    /** 已發行的 ECN 中尚未完成的執行項目。 */
    @Select("""
            SELECT f.id AS form_id, f.form_number, f.title, t.description, t.due_date, t.created_at
            FROM ecn_task t JOIN form f ON f.id = t.ecn_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE t.assignee_id = #{userId} AND t.completed_at IS NULL AND s.category = 'IN_PROGRESS' ORDER BY t.id
            """)
    List<AssignedRow> findAssigned(@Param("userId") long userId);

    /** 已發行的 ECN 中超過期限的執行項目。 */
    @Select("""
            SELECT t.id AS task_id, t.assignee_id, f.id AS form_id, f.form_number, t.description, t.due_date
            FROM ecn_task t JOIN form f ON f.id = t.ecn_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            JOIN app_user u ON u.id = t.assignee_id AND u.active
            WHERE t.completed_at IS NULL AND t.due_date < #{today} AND s.category = 'IN_PROGRESS' ORDER BY t.id
            """)
    List<OverdueRow> findOverdue(@Param("today") LocalDate today);

    /** 尚未結束的 ECN 中未完成的執行項目。team 為 null 時不限團隊。 */
    @Select("""
            <script>
            SELECT f.form_number, t.description FROM ecn_task t JOIN form f ON f.id = t.ecn_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE t.assignee_id = #{userId} AND t.completed_at IS NULL AND s.category NOT IN ('COMPLETED', 'TERMINATED')
            <if test="team != null">
              AND f.product_id IS NOT DISTINCT FROM #{team.productId,jdbcType=BIGINT}
              AND f.project_id IS NOT DISTINCT FROM #{team.projectId,jdbcType=BIGINT}
            </if>
            ORDER BY t.id
            </script>
            """)
    List<WorkRow> findWork(@Param("userId") long userId, @Param("team") TeamSubject team);
}
