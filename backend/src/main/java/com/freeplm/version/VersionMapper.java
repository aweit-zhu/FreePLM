package com.freeplm.version;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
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
