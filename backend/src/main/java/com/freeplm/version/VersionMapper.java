package com.freeplm.version;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface VersionMapper {

    record Checkout(long id, long userId, String userName, Instant checkedOutAt, int baseIterationNo,
            JsonNode workingCopy, int version) {
    }

    /** released 代表發行時採用的小版本。 */
    record Iteration(long id, long revisionId, String rev, int iterationNo, String note, boolean released,
            String createdByName, Instant createdAt) {
    }

    record Snapshot(long revisionId, long subjectId, String rev, int iterationNo, JsonNode content) {
    }

    record CheckedOut(VersionKind kind, String number, String rev) {
    }

    @Select("""
            SELECT c.id, c.checked_out_by AS user_id, u.display_name AS user_name, c.checked_out_at, c.base_iteration_no,
                   c.working_copy, c.version
            FROM checkout c JOIN app_user u ON u.id = c.checked_out_by WHERE c.${k.column} = #{revisionId}
            """)
    Checkout findCheckout(@Param("k") VersionKind kind, @Param("revisionId") long revisionId);

    @Insert("""
            INSERT INTO checkout (${k.column}, checked_out_by, base_iteration_no, working_copy)
            VALUES (#{revisionId}, #{userId}, #{iterationNo}, #{content})
            """)
    void insertCheckout(@Param("k") VersionKind kind, @Param("revisionId") long revisionId,
            @Param("userId") long userId, @Param("iterationNo") int iterationNo, @Param("content") JsonNode content);

    @Update("UPDATE checkout SET working_copy = #{content}, version = version + 1 WHERE id = #{id} AND version = #{version}")
    int saveWorkingCopy(@Param("id") long id, @Param("content") JsonNode content, @Param("version") int version);

    @Delete("DELETE FROM checkout WHERE id = #{id}")
    void deleteCheckout(@Param("id") long id);

    /** rows 的每一項包含 revisionId 與 content。 */
    @Insert("""
            INSERT INTO revision_iteration (${k.column}, iteration_no, snapshot, note, created_by)
            SELECT x."revisionId", 1, x.content, #{note}, #{actorId}
            FROM jsonb_to_recordset(#{rows}) AS x("revisionId" bigint, content jsonb)
            """)
    void insertFirstIterations(@Param("k") VersionKind kind, @Param("rows") JsonNode rows, @Param("note") String note,
            @Param("actorId") long actorId);

    /** 由資料庫比較，數字的寫法（2 與 2.0）與欄位順序不影響結果。 */
    @Select("SELECT #{a}::jsonb = #{b}::jsonb")
    boolean sameContent(@Param("a") JsonNode a, @Param("b") JsonNode b);

    @Insert("""
            INSERT INTO revision_iteration (${k.column}, iteration_no, snapshot, note, created_by)
            VALUES (#{revisionId}, #{iterationNo}, #{content}, #{note}, #{actorId})
            """)
    void insertIteration(@Param("k") VersionKind kind, @Param("revisionId") long revisionId,
            @Param("iterationNo") int iterationNo, @Param("content") JsonNode content, @Param("note") String note,
            @Param("actorId") long actorId);

    @Select("""
            SELECT i.id, r.id AS revision_id, r.rev, i.iteration_no, i.note, i.is_released AS released,
                   u.display_name AS created_by_name, i.created_at
            FROM revision_iteration i JOIN ${k.table} r ON r.id = i.${k.column}
            LEFT JOIN app_user u ON u.id = i.created_by
            WHERE r.${k.subject} = #{subjectId} ORDER BY r.rev_seq DESC, i.iteration_no DESC
            """)
    List<Iteration> findIterations(@Param("k") VersionKind kind, @Param("subjectId") long subjectId);

    @Select("""
            SELECT r.id AS revision_id, r.${k.subject} AS subject_id, r.rev, i.iteration_no, i.snapshot AS content
            FROM revision_iteration i JOIN ${k.table} r ON r.id = i.${k.column} WHERE i.id = #{id}
            """)
    Snapshot findSnapshot(@Param("k") VersionKind kind, @Param("id") long id);

    /** releasedId 等欄位為最新的已發行版次，從未發行時為 null。formId 為占用這筆資料的單據。 */
    record SubjectRow(long revisionId, LocalDate obsoleteFrom, Long releasedId, String releasedRev, Integer releasedSeq,
            LocalDate releasedFrom, Long formId, String formNumber) {
    }

    @Select("""
            SELECT r.id AS revision_id, m.obsolete_from, p.id AS released_id, p.rev AS released_rev, p.rev_seq AS released_seq,
                   p.effective_from AS released_from, f.id AS form_id, f.form_number
            FROM ${k.master} m
            JOIN LATERAL (SELECT id FROM ${k.table} WHERE ${k.subject} = m.id ORDER BY rev_seq DESC LIMIT 1) r ON true
            LEFT JOIN LATERAL (SELECT * FROM ${k.table} WHERE ${k.subject} = m.id AND status = 'RELEASED'
                               ORDER BY rev_seq DESC LIMIT 1) p ON true
            LEFT JOIN form_item i ON i.${k.subject} = m.id AND i.active LEFT JOIN form f ON f.id = i.form_id
            WHERE m.id = #{id}
            """)
    SubjectRow findSubject(@Param("k") VersionKind kind, @Param("id") long id);

    @Select("SELECT id FROM ${k.master} WHERE id = #{id} FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockSubject(@Param("k") VersionKind kind, @Param("id") long id);

    @Select("""
            SELECT p.id FROM ${k.table} r JOIN ${k.table} p ON p.${k.subject} = r.${k.subject} AND p.status = 'RELEASED'
                AND p.rev_seq < r.rev_seq
            WHERE r.id = #{id} ORDER BY p.rev_seq DESC LIMIT 1
            """)
    Long findPrevious(@Param("k") VersionKind kind, @Param("id") long revisionId);

    @Update("UPDATE ${k.table} SET status = #{status} WHERE id = #{id} AND status <> 'RELEASED'")
    int updateStatus(@Param("k") VersionKind kind, @Param("id") long revisionId, @Param("status") String status);

    @Update("""
            UPDATE ${k.table} SET status = 'RELEASED', effective_from = #{date}, released_form_id = #{formId},
                   change_note = #{note}
            WHERE id = #{id} AND status <> 'RELEASED'
            """)
    int release(@Param("k") VersionKind kind, @Param("id") long revisionId, @Param("date") LocalDate date,
            @Param("formId") long formId, @Param("note") String note);

    @Update("""
            UPDATE revision_iteration i SET is_released = true FROM ${k.table} r
            WHERE r.id = #{id} AND i.${k.column} = r.id AND i.iteration_no = r.iteration_no
            """)
    void markReleased(@Param("k") VersionKind kind, @Param("id") long revisionId);

    @Update("""
            UPDATE ${k.master} SET obsolete_from = #{date}, obsolete_form_id = #{formId}
            WHERE id = #{id} AND obsolete_from IS NULL
            """)
    int obsolete(@Param("k") VersionKind kind, @Param("id") long id, @Param("date") LocalDate date,
            @Param("formId") long formId);

    /** 明細、小版本與出庫由外鍵一併刪除。 */
    @Delete("DELETE FROM ${k.table} WHERE id = #{id} AND status <> 'RELEASED'")
    int deleteRevision(@Param("k") VersionKind kind, @Param("id") long revisionId);

    String CHECKED_OUT = """
            SELECT CASE WHEN c.part_revision_id IS NOT NULL THEN 'PART' WHEN c.bom_revision_id IS NOT NULL THEN 'BOM'
                        ELSE 'DOCUMENT' END AS kind,
                   COALESCE(p.part_number, d.document_number) AS number, COALESCE(pr.rev, br.rev, dr.rev) AS rev
            FROM checkout c
            LEFT JOIN part_revision pr ON pr.id = c.part_revision_id
            LEFT JOIN bom_revision br ON br.id = c.bom_revision_id
            LEFT JOIN bom b ON b.id = br.bom_id
            LEFT JOIN part p ON p.id = COALESCE(pr.part_id, b.part_id)
            LEFT JOIN document_revision dr ON dr.id = c.document_revision_id
            LEFT JOIN document d ON d.id = dr.document_id
            WHERE c.checked_out_by = #{userId}
            """;

    @Select(CHECKED_OUT + "ORDER BY number, kind")
    List<CheckedOut> findByUser(@Param("userId") long userId);

    /** subjectId 為零件、BOM 或文件的 id；BOM 的名稱取自其零件。 */
    record MyCheckout(VersionKind kind, long subjectId, String number, String name, String rev, Instant checkedOutAt) {
    }

    @Select("""
            SELECT CASE WHEN c.part_revision_id IS NOT NULL THEN 'PART' WHEN c.bom_revision_id IS NOT NULL THEN 'BOM'
                        ELSE 'DOCUMENT' END AS kind,
                   COALESCE(pr.part_id, br.bom_id, dr.document_id) AS subject_id, COALESCE(p.part_number, d.document_number) AS number,
                   COALESCE(pr.name, dr.name, (SELECT name FROM part_revision WHERE part_id = b.part_id ORDER BY rev_seq DESC LIMIT 1)) AS name,
                   COALESCE(pr.rev, br.rev, dr.rev) AS rev, c.checked_out_at
            FROM checkout c
            LEFT JOIN part_revision pr ON pr.id = c.part_revision_id
            LEFT JOIN bom_revision br ON br.id = c.bom_revision_id LEFT JOIN bom b ON b.id = br.bom_id
            LEFT JOIN part p ON p.id = COALESCE(pr.part_id, b.part_id)
            LEFT JOIN document_revision dr ON dr.id = c.document_revision_id LEFT JOIN document d ON d.id = dr.document_id
            WHERE c.checked_out_by = #{userId} ORDER BY c.checked_out_at
            """)
    List<MyCheckout> findCheckouts(@Param("userId") long userId);

    /** 使用者出庫中，且屬於這個產品或專案對應產品的專用資料。 */
    @Select(CHECKED_OUT + """
            AND EXISTS (SELECT 1 FROM part_product x WHERE (x.part_id = p.id OR (
                    x.part_id IN (SELECT part_id FROM part_document WHERE document_id = d.id)
                    AND NOT EXISTS (SELECT 1 FROM part_document l JOIN part s ON s.id = l.part_id
                                    WHERE l.document_id = d.id AND s.scope = 'COMMON'))) AND (
                x.product_id = #{productId,jdbcType=BIGINT} OR x.product_id IN (
                    SELECT product_id FROM project_product WHERE project_id = #{projectId,jdbcType=BIGINT})))
            ORDER BY number, kind
            """)
    List<CheckedOut> findByMember(@Param("userId") long userId, @Param("productId") Long productId,
            @Param("projectId") Long projectId);
}
