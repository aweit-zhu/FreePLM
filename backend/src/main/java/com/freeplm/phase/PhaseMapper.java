package com.freeplm.phase;

import com.freeplm.form.StateCategory;
import com.freeplm.lifecycle.TeamSubject;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface PhaseMapper {

    enum GateKind {
        AUTO, MANUAL
    }

    /** 產品或專案，以及目前的階段。 */
    record SubjectRow(String code, String name, long phaseId) {
    }

    record ReviewRow(long formId, String formNumber, StateCategory category, long ownerId, Long productId, Long projectId,
            String subjectCode, String subjectName, long fromPhaseId, String fromLabel, int fromOrder, long toPhaseId,
            String toLabel, String toCategory, boolean toRequiresEc, int toOrder, String note, JsonNode gateResults) {

        TeamSubject subject() {
            return new TeamSubject(productId, projectId);
        }

        /** 退回前一階段。 */
        boolean backward() {
            return toOrder < fromOrder;
        }
    }

    record OpenReview(long formId, String formNumber, String stateLabel) {
    }

    /** checkCode 限自動檢查，teamRoleId 限人工確認。confirmedBy 為空代表尚未確認。 */
    record GateRow(long id, GateKind kind, String checkCode, String description, boolean required, Long teamRoleId,
            String teamRole, String confirmedBy, Instant confirmedAt, String note) {
    }

    /** rev 為最新版次；released 代表曾經發行。 */
    record DedicatedPart(long id, String partNumber, String name, String rev, boolean released, LocalDate obsoleteFrom) {
    }

    record WorkRow(String formNumber, String title) {
    }

    String IS = " (r.product_id = #{s.productId,jdbcType=BIGINT} OR r.project_id = #{s.projectId,jdbcType=BIGINT}) ";
    String RELEASED = " EXISTS (SELECT 1 FROM part_revision x WHERE x.part_id = p.id AND x.status = 'RELEASED') ";

    // ---- 審查單 ----

    /** 同一對象的審查與階段改變依序執行。 */
    @Options(flushCache = FlushCachePolicy.TRUE)
    @Select("""
            <script>
            SELECT code, name, phase_id FROM
            <choose><when test="s.productId != null">product WHERE id = #{s.productId}</when>
            <otherwise>project WHERE id = #{s.projectId}</otherwise></choose> FOR UPDATE
            </script>
            """)
    SubjectRow lockSubject(@Param("s") TeamSubject subject);

    @Select("""
            SELECT r.form_id, f.form_number, s.category, f.owner_id, r.product_id, r.project_id,
                   COALESCE(p.code, j.code) AS subject_code, COALESCE(p.name, j.name) AS subject_name,
                   a.id AS from_phase_id, a.label AS from_label, a.sort_order AS from_order,
                   b.id AS to_phase_id, b.label AS to_label, b.category AS to_category, b.requires_ec AS to_requires_ec,
                   b.sort_order AS to_order, r.note, r.gate_results
            FROM phase_review r JOIN form f ON f.id = r.form_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            JOIN lifecycle_phase a ON a.id = r.from_phase_id JOIN lifecycle_phase b ON b.id = r.to_phase_id
            LEFT JOIN product p ON p.id = r.product_id LEFT JOIN project j ON j.id = r.project_id
            WHERE r.form_id = #{formId}
            """)
    ReviewRow find(@Param("formId") long formId);

    @Select("""
            SELECT r.form_id, f.form_number, s.label AS state_label
            FROM phase_review r JOIN form f ON f.id = r.form_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE r.active AND""" + IS)
    OpenReview findOpen(@Param("s") TeamSubject subject);

    @Insert("""
            INSERT INTO phase_review (form_id, product_id, project_id, from_phase_id, to_phase_id, note)
            VALUES (#{formId}, #{s.productId,jdbcType=BIGINT}, #{s.projectId,jdbcType=BIGINT}, #{from}, #{to}, #{note})
            """)
    void insert(@Param("formId") long formId, @Param("s") TeamSubject subject, @Param("from") long from, @Param("to") long to,
            @Param("note") String note);

    @Update("UPDATE phase_review SET note = #{note} WHERE form_id = #{formId}")
    void updateNote(@Param("formId") long formId, @Param("note") String note);

    @Update("UPDATE phase_review SET gate_results = #{results} WHERE form_id = #{formId}")
    void saveResults(@Param("formId") long formId, @Param("results") JsonNode results);

    /** 退回草稿後改為顯示目前的檢查結果。 */
    @Update("UPDATE phase_review SET gate_results = NULL WHERE form_id = #{formId}")
    void clearResults(@Param("formId") long formId);

    @Update("UPDATE phase_review SET active = false WHERE form_id = #{formId}")
    void close(@Param("formId") long formId);

    // ---- 檢查項目 ----

    @Select("""
            SELECT g.id, g.kind, g.check_code, g.description, g.is_required AS required, g.team_role_id, t.label AS team_role,
                   u.display_name AS confirmed_by, c.confirmed_at, c.note
            FROM phase_review r JOIN phase_gate_item g ON g.phase_id = r.to_phase_id
            LEFT JOIN team_role t ON t.id = g.team_role_id
            LEFT JOIN phase_review_check c ON c.form_id = r.form_id AND c.gate_item_id = g.id
            LEFT JOIN app_user u ON u.id = c.confirmed_by
            WHERE r.form_id = #{formId} ORDER BY g.sort_order
            """)
    List<GateRow> findGates(@Param("formId") long formId);

    @Insert("""
            INSERT INTO phase_review_check (form_id, gate_item_id, confirmed_by, note)
            VALUES (#{formId}, #{itemId}, #{userId}, #{note})
            ON CONFLICT (form_id, gate_item_id) DO UPDATE
            SET confirmed_by = EXCLUDED.confirmed_by, confirmed_at = now(), note = EXCLUDED.note
            """)
    void confirm(@Param("formId") long formId, @Param("itemId") long itemId, @Param("userId") long userId,
            @Param("note") String note);

    @Delete("DELETE FROM phase_review_check WHERE form_id = #{formId} AND gate_item_id = #{itemId}")
    int unconfirm(@Param("formId") long formId, @Param("itemId") long itemId);

    // ---- 自動檢查，回傳未通過的原因 ----

    /** 已停用的成品不檢查。 */
    @Select("""
            SELECT CASE WHEN b.id IS NULL THEN p.part_number || ' 尚未建立 BOM'
                        WHEN b.obsolete_from IS NOT NULL THEN p.part_number || ' 的 BOM 已停用'
                        ELSE p.part_number || ' 的 BOM 尚未發行' END
            FROM product_item i JOIN part p ON p.id = i.part_id LEFT JOIN bom b ON b.part_id = p.id
            WHERE i.product_id = #{productId} AND p.obsolete_from IS NULL
              AND (b.id IS NULL OR b.obsolete_from IS NOT NULL
                   OR NOT EXISTS (SELECT 1 FROM bom_revision v WHERE v.bom_id = b.id AND v.status = 'RELEASED'))
            ORDER BY p.part_number
            """)
    List<String> findUnreleasedBoms(@Param("productId") long productId);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM product_item i JOIN part p ON p.id = i.part_id
                           WHERE i.product_id = #{productId} AND p.obsolete_from IS NULL)
            """)
    boolean hasFinishedPart(@Param("productId") long productId);

    @Select("""
            SELECT p.part_number || ' 尚未發行' FROM part_product a JOIN part p ON p.id = a.part_id
            WHERE a.product_id = #{productId} AND NOT""" + RELEASED + "ORDER BY p.part_number")
    List<String> findUnreleasedParts(@Param("productId") long productId);

    /** 關聯到專用零件或成品的文件。 */
    @Select("""
            SELECT DISTINCT d.document_number || ' 尚未發行' FROM document d JOIN part_document l ON l.document_id = d.id
            WHERE (l.part_id IN (SELECT part_id FROM part_product WHERE product_id = #{productId})
                   OR l.part_id IN (SELECT part_id FROM product_item WHERE product_id = #{productId}))
              AND NOT EXISTS (SELECT 1 FROM document_revision v WHERE v.document_id = d.id AND v.status = 'RELEASED')
            ORDER BY 1
            """)
    List<String> findUnreleasedDocuments(@Param("productId") long productId);

    @Select("""
            SELECT x.code || ' ' || x.name || ' 沒有' || concat_ws('與', CASE WHEN NOT x.manager THEN '產品經理' END,
                                                                CASE WHEN NOT x.member THEN '研發成員' END)
            FROM (SELECT p.code, p.name,
                         EXISTS (SELECT 1 FROM team_member m JOIN team_role r ON r.id = m.team_role_id JOIN app_user u ON u.id = m.user_id
                                 WHERE m.product_id = p.id AND m.left_on IS NULL AND u.active AND r.code = 'PRODUCT_MANAGER') AS manager,
                         EXISTS (SELECT 1 FROM team_member m JOIN team_role r ON r.id = m.team_role_id JOIN app_user u ON u.id = m.user_id
                                 WHERE m.product_id = p.id AND m.left_on IS NULL AND u.active AND r.code = 'RD_MEMBER') AS member
                  FROM project_product pp JOIN product p ON p.id = pp.product_id WHERE pp.project_id = #{projectId}) x
            WHERE NOT (x.manager AND x.member) ORDER BY x.code
            """)
    List<String> findIncompleteTeams(@Param("projectId") long projectId);

    @Select("""
            SELECT f.form_number || ' ' || f.title || '（' || s.label || '）' FROM form f
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE f.project_id = #{projectId} AND f.id <> #{formId} AND s.category NOT IN ('COMPLETED', 'TERMINATED')
            ORDER BY f.id
            """)
    List<String> findOtherOpenForms(@Param("projectId") long projectId, @Param("formId") long formId);

    // ---- 停產與未完成的工作 ----

    /** 只適用於這個產品的專用零件，包含已停用的零件。 */
    @Select("""
            SELECT p.id, p.part_number, v.name, v.rev,""" + RELEASED + """
                   AS released, p.obsolete_from
            FROM part_product a JOIN part p ON p.id = a.part_id
            JOIN LATERAL (SELECT name, rev FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) v ON true
            WHERE a.product_id = #{productId}
              AND NOT EXISTS (SELECT 1 FROM part_product o WHERE o.part_id = p.id AND o.product_id <> #{productId})
            ORDER BY p.part_number
            """)
    List<DedicatedPart> findOnlyForProduct(@Param("productId") long productId);

    @Select("""
            SELECT f.form_number, f.title FROM phase_review r JOIN form f ON f.id = r.form_id
            WHERE r.active AND f.owner_id = #{userId} AND""" + IS)
    List<WorkRow> findWork(@Param("userId") long userId, @Param("s") TeamSubject subject);
}
