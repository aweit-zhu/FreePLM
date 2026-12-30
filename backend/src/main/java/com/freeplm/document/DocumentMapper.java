package com.freeplm.document;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
interface DocumentMapper {

    /** 狀態與零件版次相同。 */
    enum DocumentState {
        DRAFT, IN_REVIEW, PENDING, CURRENT, SUPERSEDED
    }

    record HeadRow(long documentId, String documentNumber, String rev, int iterationNo, String status) {
    }

    /** 清單的一列，版次為最新版次；currentRev 為今天的現行版次。 */
    record DocumentRow(long id, String documentNumber, DocumentType type, String name, long revisionId, String rev,
            int iterationNo, DocumentState state, String currentRev, boolean obsolete, Long checkedOutBy,
            String checkedOutByName) {
    }

    /** productId 為關聯零件的適用產品。 */
    record DocumentFilter(String keyword, DocumentType type, String state, Boolean checkedOut, Long partId, Long productId) {
    }

    record DocumentInfo(long id, String documentNumber, DocumentType type, LocalDate obsoleteFrom, boolean obsolete,
            Long obsoleteFormId, String obsoleteFormNumber) {
    }

    record RevisionRow(long id, String rev, int iterationNo, String name, DocumentState state, LocalDate effectiveFrom,
            String changeNote, Instant updatedAt, String updatedByName, Long releasedFormId, String releasedFormNumber) {
    }

    record ContentRow(DocumentType type, String name, JsonNode attributes) {
    }

    record LinkedPart(long id, String partNumber, String name, boolean common) {
    }

    /** 零件頁顯示的關聯文件。尚未發行時 currentRevisionId、currentRev 與 effectiveFrom 為 null。 */
    record PartDocument(long id, String documentNumber, DocumentType type, String name, Long currentRevisionId,
            String currentRev, LocalDate effectiveFrom, boolean obsolete) {
    }

    /** 需要別名 r 的版次與參數 today。 */
    String STATE = """
            CASE WHEN r.status != 'RELEASED' THEN r.status
                 WHEN r.effective_from > #{today} THEN 'PENDING'
                 WHEN EXISTS (SELECT 1 FROM document_revision n WHERE n.document_id = r.document_id AND n.status = 'RELEASED'
                              AND n.rev_seq > r.rev_seq AND #{today} >= n.effective_from) THEN 'SUPERSEDED'
                 ELSE 'CURRENT' END
            """;
    String LIST = """
            FROM (SELECT d.id, d.document_number, d.type, r.name, r.id AS revision_id, r.rev, r.iteration_no,
            """ + STATE + """
             AS state,
                         (SELECT x.rev FROM document_revision_at(#{today}, false) x WHERE x.document_id = d.id) AS current_rev,
                         COALESCE(#{today} >= d.obsolete_from, false) AS obsolete,
                         o.checked_out_by, u.display_name AS checked_out_by_name
                  FROM document d
                  JOIN LATERAL (SELECT * FROM document_revision WHERE document_id = d.id ORDER BY rev_seq DESC LIMIT 1) r ON true
                  LEFT JOIN checkout o ON o.document_revision_id = r.id LEFT JOIN app_user u ON u.id = o.checked_out_by) q
            <where>
              <if test="f.keyword != null">
                AND (strpos(normalize_text(q.document_number), normalize_text(#{f.keyword})) > 0
                     OR strpos(normalize_text(q.name), normalize_text(#{f.keyword})) > 0)
              </if>
              <if test="f.type != null">AND q.type = #{f.type}</if>
              <if test="f.state == 'OBSOLETE'">AND q.obsolete</if>
              <if test="f.state != null and f.state != 'OBSOLETE'">
                AND NOT q.obsolete AND (q.state = #{f.state}<if test="f.state == 'CURRENT'"> OR q.current_rev IS NOT NULL</if>)
              </if>
              <if test="f.checkedOut != null">
                AND q.checked_out_by IS <if test="f.checkedOut">NOT</if> NULL
              </if>
              <if test="f.partId != null">
                AND EXISTS (SELECT 1 FROM part_document x WHERE x.document_id = q.id AND x.part_id = #{f.partId})
              </if>
              <if test="f.productId != null">
                AND EXISTS (SELECT 1 FROM part_document x JOIN part_product y ON y.part_id = x.part_id
                            WHERE x.document_id = q.id AND y.product_id = #{f.productId})
              </if>
            </where>
            """;

    // ---- 查詢 ----

    @Select("<script>SELECT count(*) " + LIST + "</script>")
    long count(@Param("f") DocumentFilter filter, @Param("today") LocalDate today);

    @Select("<script>SELECT * " + LIST + " ORDER BY q.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<DocumentRow> find(@Param("f") DocumentFilter filter, @Param("today") LocalDate today, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select("""
            SELECT d.id, d.document_number, d.type, d.obsolete_from, COALESCE(#{today} >= d.obsolete_from, false) AS obsolete,
                   d.obsolete_form_id, f.form_number AS obsolete_form_number
            FROM document d LEFT JOIN form f ON f.id = d.obsolete_form_id WHERE d.id = #{id}
            """)
    DocumentInfo findDocument(@Param("id") long id, @Param("today") LocalDate today);

    @Select("""
            SELECT r.id, r.rev, r.iteration_no, r.name, r.effective_from, r.change_note, r.updated_at,
                   u.display_name AS updated_by_name, r.released_form_id, f.form_number AS released_form_number,
            """ + STATE + """
             AS state
            FROM document_revision r LEFT JOIN app_user u ON u.id = r.updated_by LEFT JOIN form f ON f.id = r.released_form_id
            WHERE r.document_id = #{documentId} ORDER BY r.rev_seq DESC
            """)
    List<RevisionRow> findRevisions(@Param("documentId") long documentId, @Param("today") LocalDate today);

    @Select("""
            SELECT d.id AS document_id, d.document_number, r.rev, r.iteration_no, r.status
            FROM document_revision r JOIN document d ON d.id = r.document_id WHERE r.id = #{revisionId}
            """)
    HeadRow findHead(@Param("revisionId") long revisionId);

    @Select("SELECT id FROM document WHERE id = (SELECT document_id FROM document_revision WHERE id = #{revisionId}) FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockDocumentOfRevision(@Param("revisionId") long revisionId);

    @Select("SELECT id FROM document WHERE id = #{id} FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockDocument(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM document_revision WHERE document_id = #{documentId} AND status = 'RELEASED')")
    boolean everReleased(@Param("documentId") long documentId);

    @Select("""
            SELECT d.type, r.name, r.attributes
            FROM document_revision r JOIN document d ON d.id = r.document_id WHERE r.id = #{revisionId}
            """)
    ContentRow findContent(@Param("revisionId") long revisionId);

    @Select("SELECT stored_file_id FROM document_file WHERE document_revision_id = #{revisionId} ORDER BY sort_order")
    List<Long> findFileIds(@Param("revisionId") long revisionId);

    /** 只關聯專用零件時，回傳這些零件的適用產品；關聯共用零件或沒有關聯時為空。 */
    @Select("""
            SELECT DISTINCT y.product_id FROM part_document x JOIN part_product y ON y.part_id = x.part_id
            WHERE x.document_id = #{documentId} AND NOT EXISTS (
                SELECT 1 FROM part_document c JOIN part p ON p.id = c.part_id
                WHERE c.document_id = #{documentId} AND p.scope = 'COMMON')
            """)
    Set<Long> findProductIds(@Param("documentId") long documentId);

    @Select("""
            SELECT p.id, p.part_number, v.name, p.scope = 'COMMON' AS common
            FROM part_document x JOIN part p ON p.id = x.part_id
            JOIN part_revision_at(#{today}, true) v ON v.part_id = p.id
            WHERE x.document_id = #{documentId} ORDER BY p.part_number
            """)
    List<LinkedPart> findParts(@Param("documentId") long documentId, @Param("today") LocalDate today);

    @Select("""
            SELECT d.id, d.document_number, d.type, COALESCE(r.name, w.name) AS name, r.id AS current_revision_id,
                   r.rev AS current_rev, r.effective_from, COALESCE(#{today} >= d.obsolete_from, false) AS obsolete
            FROM part_document x JOIN document d ON d.id = x.document_id
            JOIN LATERAL (SELECT name FROM document_revision WHERE document_id = d.id ORDER BY rev_seq DESC LIMIT 1) w ON true
            LEFT JOIN LATERAL (SELECT * FROM document_revision WHERE document_id = d.id AND status = 'RELEASED'
                               AND #{today} >= effective_from ORDER BY rev_seq DESC LIMIT 1) r ON true
            WHERE x.part_id = #{partId} ORDER BY d.id
            """)
    List<PartDocument> findByPart(@Param("partId") long partId, @Param("today") LocalDate today);

    // ---- 異動 ----

    @Select("SELECT EXISTS (SELECT 1 FROM document WHERE document_number = #{number})")
    boolean numberExists(@Param("number") String number);

    @Select(affectData = true, value = """
            INSERT INTO document (document_number, type, created_by) VALUES (#{number}, #{type}, #{actorId}) RETURNING id
            """)
    long insertDocument(@Param("number") String number, @Param("type") DocumentType type, @Param("actorId") long actorId);

    @Select(affectData = true, value = """
            INSERT INTO document_revision (document_id, rev, rev_seq, name, created_by, updated_by)
            VALUES (#{documentId}, 'A', 1, #{name}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertFirstRevision(@Param("documentId") long documentId, @Param("name") String name, @Param("actorId") long actorId);

    /** 複製版次的內容，建立草稿；檔案另外新增。 */
    @Select(affectData = true, value = """
            INSERT INTO document_revision (document_id, rev, rev_seq, name, attributes, created_by, updated_by)
            SELECT document_id, #{rev}, #{seq}, name, attributes, #{actorId}, #{actorId}
            FROM document_revision WHERE id = #{from} RETURNING id
            """)
    long insertNextRevision(@Param("from") long fromRevisionId, @Param("rev") String rev, @Param("seq") int seq,
            @Param("actorId") long actorId);

    @Update("UPDATE document SET type = #{type} WHERE id = #{id}")
    void updateType(@Param("id") long id, @Param("type") DocumentType type);

    @Update("""
            UPDATE document_revision SET name = #{d.name}, attributes = #{d.attributes}, iteration_no = iteration_no + 1,
                   updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updateRevision(@Param("id") long id, @Param("d") DocumentData data, @Param("actorId") long actorId);

    @Delete("DELETE FROM document_file WHERE document_revision_id = #{revisionId}")
    void deleteFiles(@Param("revisionId") long revisionId);

    @Insert("INSERT INTO document_file (document_revision_id, stored_file_id, sort_order) VALUES (#{revisionId}, #{fileId}, #{order})")
    void insertFile(@Param("revisionId") long revisionId, @Param("fileId") long fileId, @Param("order") int order);

    @Insert("""
            INSERT INTO part_document (part_id, document_id, created_by) VALUES (#{partId}, #{documentId}, #{actorId})
            ON CONFLICT DO NOTHING
            """)
    void insertPart(@Param("documentId") long documentId, @Param("partId") long partId, @Param("actorId") long actorId);

    @Delete("DELETE FROM part_document WHERE document_id = #{documentId} AND part_id = #{partId}")
    int deletePart(@Param("documentId") long documentId, @Param("partId") long partId);

    // ---- 自訂屬性的使用情形，包含小版本與尚未入庫的修改 ----

    String STORED = """
            (SELECT attributes FROM document_revision
             UNION ALL SELECT snapshot -> 'attributes' FROM revision_iteration WHERE document_revision_id IS NOT NULL
             UNION ALL SELECT working_copy -> 'attributes' FROM checkout WHERE document_revision_id IS NOT NULL) s
            """;

    @Select("SELECT DISTINCT attributes ->> #{key} FROM " + STORED + " WHERE attributes ->> #{key} IS NOT NULL")
    List<String> findAttributeValues(@Param("key") String key);

    @Select("SELECT DISTINCT k::bigint FROM " + STORED + ", jsonb_object_keys(attributes) k")
    List<Long> findUsedAttributes();
}
