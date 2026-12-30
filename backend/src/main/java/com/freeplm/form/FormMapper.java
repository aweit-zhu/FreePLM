package com.freeplm.form;

import com.freeplm.lifecycle.TeamSubject;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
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
interface FormMapper {

    /** teamCode 與 teamName 為負責的產品或專案。urgency 只有 ECR 使用，尚未填寫時為空白，其他單據為 null。effectiveDate 為發行後的生效日。 */
    record FormRow(long id, String formNumber, long typeId, String typeCode, String typeName, long typeVersionId,
            String title, String stateCode, String stateLabel, StateCategory category, long ownerId, String ownerName,
            boolean ownerActive, Long productId, Long projectId, String teamCode, String teamName, JsonNode attributes,
            String cancelReason, String urgency, LocalDate effectiveDate, Instant createdAt, Instant updatedAt, Instant closedAt, int version) {

        TeamSubject team() {
            return new TeamSubject(productId, projectId);
        }
    }

    /**
     * affectedProductId 為受影響產品，item 為受影響項目的料號或文件編號，urgency 只適用 ECR。
     * relatedProductId 為負責或影響這個產品的單據；relatedProjectId 為專案負責的單據，加上其對應產品的單據。
     * open 為 true 時只列出進行中的單據。
     */
    record FormFilter(String keyword, Long typeId, StateCategory category, String state, Long ownerId, Long productId,
            Long projectId, Long affectedProductId, String item, String urgency, LocalDate effectiveFrom, LocalDate effectiveTo,
            Long relatedProductId, Long relatedProjectId, Boolean open) {
    }

    /** active 為 false 代表人員已停用；其他資料一律為 true。 */
    record Reference(long id, String label, boolean active) {
    }

    record AttachmentRow(long fileId, String fieldKey) {
    }

    record Comment(long id, String authorName, String body, Instant createdAt) {
    }

    record PersonRow(String displayName, boolean active) {
    }

    String FROM = """
            FROM form f JOIN form_type_version v ON v.id = f.type_version_id JOIN form_type t ON t.id = v.form_type_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            JOIN app_user u ON u.id = f.owner_id
            LEFT JOIN product p ON p.id = f.product_id LEFT JOIN project j ON j.id = f.project_id
            LEFT JOIN ecr ON ecr.form_id = f.id LEFT JOIN release_form r ON r.form_id = f.id
            """;
    String FORM = """
            SELECT f.id, f.form_number, t.id AS type_id, t.code AS type_code, v.name AS type_name, f.type_version_id, f.title,
                   f.state_code, s.label AS state_label, s.category, f.owner_id, u.display_name AS owner_name,
                   u.active AS owner_active, f.product_id, f.project_id, COALESCE(p.code, j.code) AS team_code,
                   COALESCE(p.name, j.name) AS team_name, f.attributes, f.cancel_reason, ecr.urgency, r.effective_date, f.created_at, f.updated_at,
                   f.closed_at, f.version
            """ + FROM;
    /** 影響指定產品的單據：由產品的成品與專用零件沿 BOM 向下，找出包含這些零件、BOM 或相關文件的單據。 */
    String AFFECTED = "f.id IN (WITH RECURSIVE target(product_id) AS (";
    String AFFECTED_END = """
            ), down(part_id) AS (
                SELECT part_id FROM product_item WHERE product_id IN (SELECT product_id FROM target)
                UNION SELECT part_id FROM part_product WHERE product_id IN (SELECT product_id FROM target)
                UNION SELECT l.part_id FROM down JOIN active_bom_link(#{today}) l ON l.parent_part_id = down.part_id)
            SELECT i.form_id FROM form_subject i LEFT JOIN bom b ON b.id = i.bom_id
            LEFT JOIN part_document x ON x.document_id = i.document_id
            WHERE COALESCE(i.part_id, b.part_id, x.part_id) IN (SELECT part_id FROM down))
            """;
    String FILTER = """
            <where>
              <if test="f.keyword != null">
                AND (strpos(lower(f.form_number), lower(#{f.keyword})) > 0 OR strpos(lower(f.title), lower(#{f.keyword})) > 0)
              </if>
              <if test="f.typeId != null">AND t.id = #{f.typeId}</if>
              <if test="f.category != null">AND s.category = #{f.category}</if>
              <if test="f.state != null">AND f.state_code = #{f.state}</if>
              <if test="f.ownerId != null">AND f.owner_id = #{f.ownerId}</if>
              <if test="f.productId != null">AND f.product_id = #{f.productId}</if>
              <if test="f.projectId != null">AND f.project_id = #{f.projectId}</if>
              <if test="f.urgency != null">AND ecr.urgency = #{f.urgency}</if>
              <if test="f.item != null">
                AND f.id IN (SELECT i.form_id FROM form_subject i LEFT JOIN bom b ON b.id = i.bom_id
                    LEFT JOIN part ip ON ip.id = COALESCE(i.part_id, b.part_id) LEFT JOIN document d ON d.id = i.document_id
                    WHERE strpos(lower(COALESCE(ip.part_number, d.document_number)), lower(#{f.item})) > 0)
              </if>
              <if test="f.effectiveFrom != null">AND r.effective_date &gt;= #{f.effectiveFrom}</if>
              <if test="f.effectiveTo != null">AND r.effective_date &lt;= #{f.effectiveTo}</if>
              <if test="f.open == true">AND s.category NOT IN ('COMPLETED', 'TERMINATED')</if>
              <if test="f.affectedProductId != null">AND (""" + AFFECTED + "SELECT #{f.affectedProductId}::bigint" + AFFECTED_END + """
                )</if>
              <if test="f.relatedProductId != null">AND (f.product_id = #{f.relatedProductId} OR\s"""
            + AFFECTED + "SELECT #{f.relatedProductId}::bigint" + AFFECTED_END + """
                )</if>
              <if test="f.relatedProjectId != null">AND (f.project_id = #{f.relatedProjectId}
                OR f.product_id IN (SELECT product_id FROM project_product WHERE project_id = #{f.relatedProjectId}) OR\s"""
            + AFFECTED + "SELECT product_id FROM project_product WHERE project_id = #{f.relatedProjectId}" + AFFECTED_END + """
                )</if>
            </where>
            """;

    @Select("<script>" + FORM + FILTER + "ORDER BY f.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<FormRow> find(@Param("f") FormFilter filter, @Param("today") LocalDate today, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select("<script>SELECT count(*) " + FROM + FILTER + "</script>")
    long count(@Param("f") FormFilter filter, @Param("today") LocalDate today);

    @Select(FORM + "WHERE f.id = #{id}")
    FormRow findForm(@Param("id") long id);

    /** 同一張單據的異動依序執行，之後才讀取內容。 */
    @Options(flushCache = FlushCachePolicy.TRUE)
    @Select("SELECT id FROM form WHERE id = #{id} FOR UPDATE")
    Long lock(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM form WHERE form_number = #{number})")
    boolean numberExists(@Param("number") String number);

    @Select(affectData = true, value = """
            INSERT INTO form (form_number, type_version_id, title, state_code, owner_id, product_id, project_id, attributes,
                              created_by, updated_by)
            VALUES (#{number}, #{versionId}, #{title}, #{state}, #{actorId}, #{team.productId,jdbcType=BIGINT},
                    #{team.projectId,jdbcType=BIGINT}, #{attributes}, #{actorId}, #{actorId})
            RETURNING id
            """)
    long insert(@Param("number") String number, @Param("versionId") long versionId, @Param("title") String title,
            @Param("state") String state, @Param("team") TeamSubject team, @Param("attributes") JsonNode attributes,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE form SET title = #{title}, product_id = #{team.productId,jdbcType=BIGINT},
                   project_id = #{team.projectId,jdbcType=BIGINT}, attributes = #{attributes}, version = version + 1,
                   updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("title") String title, @Param("team") TeamSubject team,
            @Param("attributes") JsonNode attributes, @Param("version") int version, @Param("actorId") long actorId);

    @Update("""
            UPDATE form SET state_code = #{state}, closed_at = CASE WHEN #{closed} THEN now() END,
                   cancel_reason = #{cancelReason,jdbcType=VARCHAR}, version = version + 1, updated_at = now(),
                   updated_by = #{actorId,jdbcType=BIGINT}
            WHERE id = #{id}
            """)
    void updateState(@Param("id") long id, @Param("state") String state, @Param("closed") boolean closed,
            @Param("cancelReason") String cancelReason, @Param("actorId") Long actorId);

    @Update("""
            UPDATE form SET owner_id = #{ownerId}, version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id}
            """)
    void updateOwner(@Param("id") long id, @Param("ownerId") long ownerId, @Param("actorId") long actorId);

    /** 停用帳號時列出尚未結束的單據。 */
    @Select(FORM + "WHERE f.owner_id = #{userId} AND s.category NOT IN ('COMPLETED', 'TERMINATED') ORDER BY f.id")
    List<FormRow> findOpenByOwner(@Param("userId") long userId);

    @Select("SELECT display_name, active FROM app_user WHERE id = #{id}")
    PersonRow findPerson(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM product WHERE id = #{id})")
    boolean productExists(@Param("id") long id);

    /** 避免在建立單據的同時結案或取消專案。 */
    @Select("SELECT run_state FROM project WHERE id = #{id} FOR SHARE")
    String lockProjectState(@Param("id") long id);

    // ---- 附件與留言 ----

    @Select("SELECT stored_file_id AS file_id, field_key FROM form_attachment WHERE form_id = #{id} ORDER BY stored_file_id")
    List<AttachmentRow> findAttachments(@Param("id") long formId);

    @Insert("""
            INSERT INTO form_attachment (form_id, stored_file_id, field_key)
            VALUES (#{id}, #{fileId}, #{fieldKey,jdbcType=VARCHAR})
            """)
    void insertAttachment(@Param("id") long formId, @Param("fileId") long fileId, @Param("fieldKey") String fieldKey);

    @Delete("DELETE FROM form_attachment WHERE form_id = #{id} AND stored_file_id = #{fileId}")
    int deleteAttachment(@Param("id") long formId, @Param("fileId") long fileId);

    @Select("""
            SELECT c.id, u.display_name AS author_name, c.body, c.created_at
            FROM doc_comment c JOIN app_user u ON u.id = c.author_id WHERE c.form_id = #{id} ORDER BY c.id
            """)
    List<Comment> findComments(@Param("id") long formId);

    /** 留言後需要通知的人：申請人、目前的簽核人與曾經留言的人，不含留言者與已停用的帳號。 */
    @Select("""
            SELECT u.id FROM app_user u WHERE u.active AND u.id <> #{authorId} AND (
                u.id = (SELECT owner_id FROM form WHERE id = #{id})
                OR EXISTS (SELECT 1 FROM doc_comment WHERE form_id = #{id} AND author_id = u.id)
                OR EXISTS (SELECT 1 FROM approval_task t JOIN approval_step s ON s.id = t.step_id JOIN approval_instance i ON i.id = s.instance_id
                           WHERE i.form_id = #{id} AND t.status = 'PENDING' AND t.assignee_id = u.id))
            ORDER BY u.id
            """)
    List<Long> findCommentRecipients(@Param("id") long formId, @Param("authorId") long authorId);

    @Insert("INSERT INTO doc_comment (form_id, author_id, body) VALUES (#{id}, #{authorId}, #{body})")
    void insertComment(@Param("id") long formId, @Param("authorId") long authorId, @Param("body") String body);

    // ---- 屬性引用的資料 ----

    @Select("""
            <script>
            <choose>
              <when test="type.name() == 'PERSON'">
                SELECT id, display_name || '（' || username || '）' AS label, active FROM app_user</when>
              <when test="type.name() == 'PART'">
                SELECT p.id, p.part_number || ' ' || (SELECT r.name FROM part_revision r WHERE r.part_id = p.id
                    ORDER BY r.rev_seq DESC LIMIT 1) AS label, true AS active FROM part p</when>
              <when test="type.name() == 'BOM'">
                SELECT b.id, p.part_number || ' ' || (SELECT r.name FROM part_revision r WHERE r.part_id = p.id
                    ORDER BY r.rev_seq DESC LIMIT 1) AS label, true AS active FROM bom b JOIN part p ON p.id = b.part_id</when>
              <when test="type.name() == 'DOCUMENT'">
                SELECT d.id, d.document_number || ' ' || (SELECT r.name FROM document_revision r WHERE r.document_id = d.id
                    ORDER BY r.rev_seq DESC LIMIT 1) AS label, true AS active FROM document d</when>
              <when test="type.name() == 'PRODUCT'">SELECT id, code || ' ' || name AS label, true AS active FROM product</when>
              <when test="type.name() == 'PROJECT'">SELECT id, code || ' ' || name AS label, true AS active FROM project</when>
              <when test="type.name() == 'FORM'">SELECT id, form_number || ' ' || title AS label, true AS active FROM form</when>
            </choose>
            <choose><when test="type.name() == 'PART' or type.name() == 'DOCUMENT' or type.name() == 'BOM'">
              WHERE <choose><when test="type.name() == 'PART'">p</when><when test="type.name() == 'BOM'">b</when>
              <otherwise>d</otherwise></choose>.id IN</when><otherwise>WHERE id IN</otherwise></choose>
            <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            </script>
            """)
    List<Reference> findReferences(@Param("type") FieldType type, @Param("ids") Collection<Long> ids);
}
