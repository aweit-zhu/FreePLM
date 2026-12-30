package com.freeplm.change;

import com.freeplm.lifecycle.TeamSubject;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** BOM 採用確認。 */
@Mapper
interface AdoptionMapper {

    enum Result {
        PENDING, AGREED, DISAGREED, CANCELLED, REASSIGNED
    }

    /** 改版零件的一個使用處。ownerId 為 BOM 最近一次發行單據的申請人，沒有發行單據時為 null。 */
    record Usage(long partId, long bomId, Long ownerId) {
    }

    /** quantity 為現行 BOM 的用量，substitute 代表作為替代料使用。comment 為不同意或改派的原因。 */
    record Confirm(long id, int roundNo, long partId, String partNumber, long bomId, String bomPartNumber, String bomPartName,
            long assigneeId, String assigneeName, boolean assigneeActive, Result result, Long actedBy, String actedByName,
            Instant actedAt, String comment, Instant createdAt) {
    }

    /** 同一張單據、同一位確認人的待辦。 */
    record PendingRow(long formId, String formNumber, String title, String typeName, String ownerName, long assigneeId,
            String assigneeName, int boms, Instant createdAt, LocalDate dueDate, boolean overdue) {
    }

    /** userId 為需要提醒的人：確認人或目前的代理人。 */
    record OverdueRow(long formId, long assigneeId, long userId, String formNumber, String title, LocalDate dueDate) {
    }

    record WorkRow(String formNumber, String title, String bomPartNumber) {
    }

    /** 改版零件被哪些現行或已排定生效的 BOM 直接使用，不含同一張單據改版或停用的 BOM。 */
    @Select("""
            SELECT DISTINCT i.part_id, b.id AS bom_id, f.owner_id
            FROM form_item i JOIN active_bom_link(#{today}) l ON l.part_id = i.part_id
            JOIN bom_revision r ON r.id = l.bom_revision_id AND r.status = 'RELEASED' JOIN bom b ON b.id = r.bom_id
            JOIN LATERAL (SELECT released_form_id FROM bom_revision WHERE bom_id = b.id AND status = 'RELEASED'
                          ORDER BY rev_seq DESC LIMIT 1) n ON true
            LEFT JOIN form f ON f.id = n.released_form_id
            WHERE i.form_id = #{formId} AND i.action = 'REVISE'
              AND NOT EXISTS (SELECT 1 FROM form_item x WHERE x.form_id = i.form_id AND x.bom_id = b.id)
            ORDER BY i.part_id, b.id
            """)
    List<Usage> findUsages(@Param("formId") long formId, @Param("today") LocalDate today);

    /** 帳號啟用中，且仍在 BOM 適用產品的團隊，或對應這些產品的專案團隊；共用 BOM 不限團隊。 */
    @Select("""
            SELECT EXISTS (SELECT 1 FROM app_user u JOIN bom b ON b.id = #{bomId} WHERE u.id = #{userId} AND u.active AND (
                NOT EXISTS (SELECT 1 FROM part_product x WHERE x.part_id = b.part_id)
                OR EXISTS (SELECT 1 FROM part_product x JOIN team_member m ON m.user_id = u.id AND m.left_on IS NULL
                           LEFT JOIN project_product pp ON pp.project_id = m.project_id
                           WHERE x.part_id = b.part_id AND x.product_id IN (m.product_id, pp.product_id))))
            """)
    boolean canConfirm(@Param("bomId") long bomId, @Param("userId") long userId);

    /** BOM 適用產品的產品經理。 */
    @Select("""
            SELECT m.user_id FROM bom b JOIN part_product x ON x.part_id = b.part_id
            JOIN team_member m ON m.product_id = x.product_id AND m.left_on IS NULL
            JOIN team_role r ON r.id = m.team_role_id AND r.code = 'PRODUCT_MANAGER' JOIN app_user u ON u.id = m.user_id AND u.active
            WHERE b.id = #{bomId} ORDER BY x.product_id, m.id
            """)
    List<Long> findProductManagers(@Param("bomId") long bomId);

    @Select("""
            SELECT m.user_id FROM team_member m JOIN team_role r ON r.id = m.team_role_id AND r.code = 'RD_LEAD'
            JOIN app_user u ON u.id = m.user_id AND u.active
            WHERE m.left_on IS NULL AND (m.product_id = #{t.productId,jdbcType=BIGINT} OR m.project_id = #{t.projectId,jdbcType=BIGINT})
            ORDER BY m.id
            """)
    List<Long> findLeads(@Param("t") TeamSubject team);

    @Insert("""
            INSERT INTO adoption_confirm (form_id, round_no, part_id, bom_id, assignee_id, result, acted_by, acted_at)
            VALUES (#{formId}, #{round}, #{u.partId}, #{u.bomId}, #{assigneeId}, #{result},
                    CASE WHEN #{result} = 'AGREED' THEN #{assigneeId} END, CASE WHEN #{result} = 'AGREED' THEN now() END)
            """)
    void insert(@Param("formId") long formId, @Param("round") int roundNo, @Param("u") Usage usage,
            @Param("assigneeId") long assigneeId, @Param("result") Result result);

    @Select("""
            SELECT c.id, c.round_no, c.part_id, p.part_number, c.bom_id, q.part_number AS bom_part_number, n.name AS bom_part_name,
                   c.assignee_id, a.display_name AS assignee_name, a.active AS assignee_active, c.result, c.acted_by,
                   x.display_name AS acted_by_name, c.acted_at, c.comment, c.created_at
            FROM adoption_confirm c JOIN part p ON p.id = c.part_id JOIN bom b ON b.id = c.bom_id JOIN part q ON q.id = b.part_id
            JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = q.id ORDER BY rev_seq DESC LIMIT 1) n ON true
            JOIN app_user a ON a.id = c.assignee_id LEFT JOIN app_user x ON x.id = c.acted_by
            WHERE c.form_id = #{formId} ORDER BY c.round_no DESC, q.part_number, p.part_number, c.id
            """)
    List<Confirm> findByForm(@Param("formId") long formId);

    @Update("""
            UPDATE adoption_confirm SET result = #{result}, acted_by = #{actorId}, acted_at = now(), comment = #{comment}
            WHERE form_id = #{formId} AND assignee_id = #{assigneeId} AND result = 'PENDING'
            """)
    int decide(@Param("formId") long formId, @Param("assigneeId") long assigneeId, @Param("result") Result result,
            @Param("actorId") long actorId, @Param("comment") String comment);

    @Update("UPDATE adoption_confirm SET result = 'CANCELLED' WHERE form_id = #{formId} AND result = 'PENDING'")
    void cancel(@Param("formId") long formId);

    /** 改派後的新資料；原本的資料須已改為 REASSIGNED。 */
    @Insert("""
            INSERT INTO adoption_confirm (form_id, round_no, part_id, bom_id, assignee_id, reassigned_from_id)
            SELECT form_id, round_no, part_id, bom_id, #{userId}, id FROM adoption_confirm WHERE id = #{id}
            """)
    void insertReassigned(@Param("id") long fromId, @Param("userId") long userId);

    // ---- 待辦 ----

    /** 自己與目前代理對象的待確認項目；自己申請的單據不能代為確認，因此不列出。 */
    @Select("""
            SELECT f.id AS form_id, f.form_number, f.title, v.name AS type_name, o.display_name AS owner_name, c.assignee_id,
                   a.display_name AS assignee_name, count(DISTINCT c.bom_id) AS boms, min(c.created_at) AS created_at,
                   (min(c.created_at) AT TIME ZONE 'Asia/Taipei')::date + #{days}::int AS due_date,
                   #{today} > (min(c.created_at) AT TIME ZONE 'Asia/Taipei')::date + #{days}::int AS overdue
            FROM adoption_confirm c JOIN form f ON f.id = c.form_id JOIN form_type_version v ON v.id = f.type_version_id
            JOIN app_user o ON o.id = f.owner_id JOIN app_user a ON a.id = c.assignee_id
            WHERE c.result = 'PENDING' AND f.owner_id <> #{userId}
              AND (c.assignee_id = #{userId} OR c.assignee_id IN (SELECT delegator_id FROM approval_delegation
                    WHERE delegate_id = #{userId} AND #{today} BETWEEN start_date AND end_date))
            GROUP BY f.id, v.name, o.display_name, c.assignee_id, a.display_name ORDER BY created_at, f.id
            """)
    List<PendingRow> findPending(@Param("userId") long userId, @Param("today") LocalDate today, @Param("days") int dueDays);

    /** 超過處理期限的採用確認。單據申請人不能代為確認，因此不提醒。 */
    @Select("""
            SELECT f.id AS form_id, c.assignee_id, r.id AS user_id, f.form_number, f.title, c.due_date
            FROM (SELECT c.form_id, c.assignee_id, (min(c.created_at) AT TIME ZONE 'Asia/Taipei')::date + #{days}::int AS due_date
                  FROM adoption_confirm c WHERE c.result = 'PENDING' GROUP BY c.form_id, c.assignee_id) c
            JOIN form f ON f.id = c.form_id
            CROSS JOIN LATERAL (SELECT c.assignee_id AS id UNION SELECT delegate_id FROM approval_delegation
                WHERE delegator_id = c.assignee_id AND #{today} BETWEEN start_date AND end_date) r
            JOIN app_user u ON u.id = r.id AND u.active
            WHERE #{today} > c.due_date AND r.id <> f.owner_id ORDER BY f.id, r.id
            """)
    List<OverdueRow> findOverdue(@Param("today") LocalDate today, @Param("days") int dueDays);

    /** team 為 null 時不限團隊；否則限單據的負責團隊，或 BOM 適用產品的團隊。 */
    @Select("""
            <script>
            SELECT f.form_number, f.title, p.part_number AS bom_part_number
            FROM adoption_confirm c JOIN form f ON f.id = c.form_id JOIN bom b ON b.id = c.bom_id JOIN part p ON p.id = b.part_id
            WHERE c.assignee_id = #{userId} AND c.result = 'PENDING'
            <if test="team != null">
              AND (f.product_id = #{team.productId,jdbcType=BIGINT} OR f.project_id = #{team.projectId,jdbcType=BIGINT}
                   OR EXISTS (SELECT 1 FROM part_product x WHERE x.part_id = b.part_id AND (
                       x.product_id = #{team.productId,jdbcType=BIGINT} OR x.product_id IN (
                           SELECT product_id FROM project_product WHERE project_id = #{team.projectId,jdbcType=BIGINT}))))
            </if>
            ORDER BY c.id
            </script>
            """)
    List<WorkRow> findWork(@Param("userId") long userId, @Param("team") TeamSubject team);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM adoption_confirm
                           WHERE form_id = #{formId} AND assignee_id = #{userId} AND result = 'PENDING')
            """)
    boolean hasPending(@Param("formId") long formId, @Param("userId") long userId);

    @Select("SELECT display_name FROM app_user WHERE id = #{id} AND active")
    String findActiveName(@Param("id") long userId);
}
