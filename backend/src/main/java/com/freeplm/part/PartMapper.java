package com.freeplm.part;

import com.freeplm.part.PartService.PartContent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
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
interface PartMapper {

    enum PartScope {
        COMMON, DEDICATED
    }

    enum PartSource {
        MAKE, BUY
    }

    /** 版次狀態；已發行再依日期分為待生效、現行與已被取代。 */
    enum RevisionState {
        DRAFT, IN_REVIEW, PENDING, CURRENT, SUPERSEDED;

        boolean released() {
            return this != DRAFT && this != IN_REVIEW;
        }
    }

    record Part(long id, String partNumber, long categoryId, String categoryCode, String categoryName, long uomId,
            String uomCode, String uomName, PartScope scope, LocalDate obsoleteFrom, boolean obsolete, Long obsoleteFormId,
            String obsoleteFormNumber, Long createdBy, int version) {
    }

    record Revision(long id, long partId, String rev, int iterationNo, String name, String specification,
            PartSource source, JsonNode attributes, RevisionState state, LocalDate effectiveFrom, String changeNote,
            Instant updatedAt, String updatedByName, Long releasedFormId, String releasedFormNumber) {

        boolean released() {
            return state.released();
        }

        /** 發行後只以大版次表示。 */
        public String label() {
            return released() ? rev : rev + "." + iterationNo;
        }
    }

    record NewPart(long id, String partNumber) {
    }

    record NewRevision(long id, long partId) {
    }

    record ProductRef(long id, String code, String name) {
    }

    /** 清單的一列，內容取自最新版次；currentRev 為今天的現行版次。 */
    record PartRow(long id, String partNumber, String name, String specification, String categoryName, String uomCode,
            PartSource source, PartScope scope, String products, String rev, int iterationNo, RevisionState state,
            String currentRev, boolean obsolete, LocalDate obsoleteFrom, long revisionId, Long checkedOutBy,
            String checkedOutByName) {
    }

    record HeadRow(long partId, String partNumber, String rev, int iterationNo, String status) {
    }

    record DataRow(long categoryId, long uomId, PartScope scope, String name, String specification, PartSource source,
            JsonNode attributes) {

        PartData with(Set<Long> productIds) {
            return new PartData(categoryId, uomId, scope, List.copyOf(productIds), name, specification, source, attributes);
        }
    }

    /**
     * 皆可省略。state 為 OBSOLETE 時查詢已停用的零件，其他狀態不含已停用。
     * includeShared 搭配 productId 或 projectId，一併列出這些產品的 BOM 使用的共用零件。
     */
    record PartFilter(String keyword, Long categoryId, PartSource source, PartScope scope, Long productId,
            Long projectId, Boolean includeShared, Boolean checkedOut, String state) {
    }

    String PART = """
            SELECT p.id, p.part_number, p.category_id, c.code AS category_code, c.name AS category_name, p.uom_id,
                   u.code AS uom_code, u.name AS uom_name, p.scope, p.obsolete_from,
                   COALESCE(#{today} >= p.obsolete_from, false) AS obsolete, p.obsolete_form_id,
                   o.form_number AS obsolete_form_number, p.created_by, p.version
            FROM part p JOIN part_category c ON c.id = p.category_id JOIN uom u ON u.id = p.uom_id
            LEFT JOIN form o ON o.id = p.obsolete_form_id
            """;
    /** 需要別名 r 的版次與參數 today。 */
    String STATE = """
            CASE WHEN r.status != 'RELEASED' THEN r.status
                 WHEN r.effective_from > #{today} THEN 'PENDING'
                 WHEN EXISTS (SELECT 1 FROM part_revision n WHERE n.part_id = r.part_id AND n.status = 'RELEASED'
                              AND n.rev_seq > r.rev_seq AND #{today} >= n.effective_from) THEN 'SUPERSEDED'
                 ELSE 'CURRENT' END
            """;
    String REVISION = """
            SELECT r.id, r.part_id, r.rev, r.iteration_no, r.name, r.specification, r.source, r.attributes,
                   r.effective_from, r.change_note, r.updated_at, u.display_name AS updated_by_name,
                   r.released_form_id, f.form_number AS released_form_number,
            """ + STATE + """
             AS state
            FROM part_revision r LEFT JOIN app_user u ON u.id = r.updated_by LEFT JOIN form f ON f.id = r.released_form_id
            """;
    String LIST = """
            FROM part p JOIN part_category c ON c.id = p.category_id JOIN uom u ON u.id = p.uom_id
            <where>
              <if test="f.categoryId != null">
                AND p.category_id IN (WITH RECURSIVE down AS (
                    SELECT id FROM part_category WHERE id = #{f.categoryId}
                    UNION SELECT s.id FROM part_category s JOIN down ON s.parent_id = down.id) SELECT id FROM down)
              </if>
              <if test="f.scope != null">AND p.scope = #{f.scope}</if>
              <if test="f.productId != null or f.projectId != null">
                AND p.id IN (WITH RECURSIVE used AS (
                    SELECT part_id FROM part_product WHERE
                      <if test="f.productId != null">product_id = #{f.productId}</if>
                      <if test="f.productId == null">
                        product_id IN (SELECT product_id FROM project_product WHERE project_id = #{f.projectId})
                      </if>
                    <if test="f.includeShared == true">
                      UNION SELECT l.part_id FROM used JOIN active_bom_link(#{today}) l ON l.parent_part_id = used.part_id
                    </if>) SELECT part_id FROM used)
              </if>
              <if test="f.checkedOut != null">
                AND <if test="!f.checkedOut">NOT</if> EXISTS (SELECT 1 FROM checkout o
                    JOIN part_revision x ON x.id = o.part_revision_id WHERE x.part_id = p.id)
              </if>
              <if test="f.state == 'OBSOLETE'">AND #{today} >= p.obsolete_from</if>
              <if test="f.state != null and f.state != 'OBSOLETE'">
                AND (p.obsolete_from IS NULL OR p.obsolete_from > #{today})
              </if>
              AND EXISTS (SELECT 1 FROM (SELECT r.*, """ + STATE + """
             AS state FROM part_revision r WHERE r.part_id = p.id) v
                WHERE v.state != 'SUPERSEDED'
                <if test="f.source != null">AND v.source = #{f.source}</if>
                <if test="f.state != null and f.state != 'OBSOLETE'">AND v.state = #{f.state}</if>
                <if test="f.keyword != null">
                  AND (strpos(normalize_text(p.part_number), normalize_text(#{f.keyword})) > 0
                       OR strpos(v.name_normalized, normalize_text(#{f.keyword})) > 0
                       OR strpos(v.specification_normalized, normalize_text(#{f.keyword})) > 0)
                </if>)
            </where>
            """;

    // ---- 查詢 ----

    @Select("<script>SELECT count(*) " + LIST + "</script>")
    long count(@Param("f") PartFilter filter, @Param("today") LocalDate today);

    @Select("<script>" + """
            SELECT q.*, r.name, r.specification, r.source, r.rev, r.iteration_no, r.id AS revision_id,
                   o.checked_out_by, u.display_name AS checked_out_by_name,
            """ + STATE + """
             AS state,
                   (SELECT x.rev FROM part_revision x WHERE x.part_id = q.id AND x.status = 'RELEASED'
                    AND #{today} >= x.effective_from ORDER BY x.rev_seq DESC LIMIT 1) AS current_rev,
                   (SELECT string_agg(d.code, '、' ORDER BY d.code) FROM part_product x
                    JOIN product d ON d.id = x.product_id WHERE x.part_id = q.id) AS products
            FROM (SELECT p.id, p.part_number, c.name AS category_name, u.code AS uom_code, p.scope, p.obsolete_from,
                         COALESCE(#{today} >= p.obsolete_from, false) AS obsolete
            """ + LIST + """
                  ORDER BY p.part_number LIMIT #{limit} OFFSET #{offset}) q
            JOIN LATERAL (SELECT * FROM part_revision WHERE part_id = q.id ORDER BY rev_seq DESC LIMIT 1) r ON true
            LEFT JOIN checkout o ON o.part_revision_id = r.id LEFT JOIN app_user u ON u.id = o.checked_out_by
            ORDER BY q.part_number
            </script>
            """)
    List<PartRow> find(@Param("f") PartFilter filter, @Param("today") LocalDate today, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select(PART + "WHERE p.id = #{id}")
    Part findPart(@Param("id") long id, @Param("today") LocalDate today);

    /** 同一零件的修改、歸屬變更與成品指定依序執行。 */
    @Select("SELECT id FROM part WHERE id = #{id} FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockPart(@Param("id") long id);

    @Select("SELECT id FROM part WHERE id = (SELECT part_id FROM part_revision WHERE id = #{revisionId}) FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockPartOfRevision(@Param("revisionId") long revisionId);

    @Select("""
            SELECT p.id AS part_id, p.part_number, r.rev, r.iteration_no, r.status
            FROM part_revision r JOIN part p ON p.id = r.part_id WHERE r.id = #{revisionId}
            """)
    HeadRow findHead(@Param("revisionId") long revisionId);

    @Select("""
            SELECT p.category_id, p.uom_id, p.scope, r.name, r.specification, r.source, r.attributes
            FROM part_revision r JOIN part p ON p.id = r.part_id WHERE r.id = #{revisionId}
            """)
    DataRow findData(@Param("revisionId") long revisionId);

    @Select("SELECT EXISTS (SELECT 1 FROM part_revision WHERE part_id = #{partId} AND status = 'RELEASED')")
    boolean everReleased(@Param("partId") long partId);

    @Select("""
            <script>
            SELECT code FROM product WHERE id IN
            <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach> ORDER BY code
            </script>
            """)
    List<String> findProductCodes(@Param("ids") Collection<Long> ids);

    @Select(REVISION + "WHERE r.part_id = #{partId} ORDER BY r.rev_seq DESC")
    List<Revision> findRevisions(@Param("partId") long partId, @Param("today") LocalDate today);

    @Select("""
            SELECT d.id, d.code, d.name FROM part_product x JOIN product d ON d.id = x.product_id
            WHERE x.part_id = #{partId} ORDER BY d.code
            """)
    List<ProductRef> findProducts(@Param("partId") long partId);

    @Select("SELECT EXISTS (SELECT 1 FROM part WHERE part_number = #{partNumber})")
    boolean partNumberExists(@Param("partNumber") String partNumber);

    @Select("""
            <script>
            SELECT part_number FROM part WHERE part_number IN
            <foreach collection="numbers" item="n" open="(" separator="," close=")">#{n}</foreach>
            </script>
            """)
    List<String> findExistingNumbers(@Param("numbers") Collection<String> numbers);

    @Select("SELECT id, code, name FROM product ORDER BY code")
    List<ProductRef> findAllProducts();

    // ---- 異動 ----

    @Select(affectData = true, value = """
            INSERT INTO part (part_number, category_id, uom_id, scope, created_by, updated_by)
            VALUES (#{partNumber}, #{c.categoryId}, #{c.uomId}, #{c.scope}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertPart(@Param("partNumber") String partNumber, @Param("c") PartContent content,
            @Param("actorId") long actorId);

    @Select(affectData = true, value = """
            INSERT INTO part_revision (part_id, rev, rev_seq, name, specification, source, attributes, created_by, updated_by)
            VALUES (#{partId}, 'A', 1, #{c.name}, #{c.specification}, #{c.source}, #{attributes}, #{actorId}, #{actorId})
            RETURNING id
            """)
    long insertFirstRevision(@Param("partId") long partId, @Param("c") PartContent content,
            @Param("attributes") JsonNode attributes, @Param("actorId") long actorId);

    /** 複製版次的內容，建立草稿。 */
    @Select(affectData = true, value = """
            INSERT INTO part_revision (part_id, rev, rev_seq, name, specification, source, attributes, created_by, updated_by)
            SELECT part_id, #{rev}, #{seq}, name, specification, source, attributes, #{actorId}, #{actorId}
            FROM part_revision WHERE id = #{from} RETURNING id
            """)
    long insertNextRevision(@Param("from") long fromRevisionId, @Param("rev") String rev, @Param("seq") int seq,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE part SET category_id = #{c.categoryId}, uom_id = #{c.uomId}, scope = #{c.scope}, updated_at = now(),
                   updated_by = #{actorId}, version = version + 1
            WHERE id = #{id}
            """)
    int updatePart(@Param("id") long id, @Param("c") PartData data, @Param("actorId") long actorId);

    @Update("""
            UPDATE part_revision SET name = #{c.name}, specification = #{c.specification}, source = #{c.source},
                   attributes = #{c.attributes}, iteration_no = iteration_no + 1, updated_at = now(),
                   updated_by = #{actorId}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updateRevision(@Param("id") long id, @Param("c") PartData data, @Param("actorId") long actorId);

    @Update("""
            UPDATE part SET scope = #{scope}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateScope(@Param("id") long id, @Param("scope") PartScope scope, @Param("version") int version,
            @Param("actorId") long actorId);

    @Delete("DELETE FROM part_product WHERE part_id = #{partId}")
    void deleteProducts(@Param("partId") long partId);

    /** 整批建立。rows 的每一項包含 number、categoryId、uomId 與 scope。 */
    @Select(affectData = true, value = """
            INSERT INTO part (part_number, category_id, uom_id, scope, created_by, updated_by)
            SELECT x.number, x."categoryId", x."uomId", x.scope, #{actorId}, #{actorId}
            FROM jsonb_to_recordset(#{rows}) AS x(number text, "categoryId" bigint, "uomId" bigint, scope text)
            RETURNING id, part_number
            """)
    List<NewPart> insertParts(@Param("rows") JsonNode rows, @Param("actorId") long actorId);

    /** rows 的每一項包含 partId、name、specification、source 與 attributes。id 為版次，partId 為零件。 */
    @Select(affectData = true, value = """
            INSERT INTO part_revision (part_id, rev, rev_seq, name, specification, source, attributes, created_by, updated_by)
            SELECT x."partId", 'A', 1, x.name, x.specification, x.source, x.attributes, #{actorId}, #{actorId}
            FROM jsonb_to_recordset(#{rows}) AS x("partId" bigint, name text, specification text, source text, attributes jsonb)
            RETURNING id, part_id
            """)
    List<NewRevision> insertFirstRevisions(@Param("rows") JsonNode rows, @Param("actorId") long actorId);

    /** rows 的每一項包含 partId 與 productId。 */
    @Insert("""
            INSERT INTO part_product (part_id, product_id) SELECT x."partId", x."productId"
            FROM jsonb_to_recordset(#{rows}) AS x("partId" bigint, "productId" bigint)
            """)
    void insertProducts(@Param("rows") JsonNode rows);

    /** 產品不存在時不會新增。 */
    @Insert("INSERT INTO part_product (part_id, product_id) SELECT #{partId}, id FROM product WHERE id = #{productId}")
    int insertProduct(@Param("partId") long partId, @Param("productId") long productId);

    @Delete("DELETE FROM part_revision WHERE part_id = #{partId}")
    void deleteRevisions(@Param("partId") long partId);

    @Delete("DELETE FROM part WHERE id = #{id} AND version = #{version}")
    int deletePart(@Param("id") long id, @Param("version") int version);

    // ---- 成品料號 ----

    /** 以這個零件為成品的產品。 */
    @Select("""
            SELECT d.id, d.code, d.name FROM product_item i JOIN product d ON d.id = i.product_id
            WHERE i.part_id = #{partId}
            """)
    ProductRef findItemProduct(@Param("partId") long partId);

    @Select("SELECT id, code, name FROM product WHERE id = #{id} FOR SHARE")
    ProductRef holdProduct(@Param("id") long id);

    @Select("SELECT p.part_number FROM product_item i JOIN part p ON p.id = i.part_id WHERE i.product_id = #{productId} "
            + "ORDER BY p.part_number")
    List<String> findItemNumbers(@Param("productId") long productId);

    @Select("""
            SELECT p.id, p.part_number AS code, r.name FROM product_item i JOIN part p ON p.id = i.part_id
            JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) r ON true
            WHERE i.product_id = #{productId} ORDER BY p.part_number
            """)
    List<ProductRef> findItems(@Param("productId") long productId);

    @Insert("INSERT INTO product_item (product_id, part_id) VALUES (#{productId}, #{partId})")
    void insertItem(@Param("productId") long productId, @Param("partId") long partId);

    @Delete("DELETE FROM product_item WHERE product_id = #{productId} AND part_id = #{partId}")
    int deleteItem(@Param("productId") long productId, @Param("partId") long partId);

    // ---- 自訂屬性的使用情形 ----

    String STORED_ATTRIBUTES = """
            (SELECT attributes FROM part_revision
             UNION ALL SELECT snapshot -> 'attributes' FROM revision_iteration WHERE part_revision_id IS NOT NULL
             UNION ALL SELECT working_copy -> 'attributes' FROM checkout WHERE part_revision_id IS NOT NULL) s
            """;

    @Select("SELECT DISTINCT attributes ->> #{key} FROM " + STORED_ATTRIBUTES + " WHERE attributes ->> #{key} IS NOT NULL")
    List<String> findAttributeValues(@Param("key") String key);

    @Select("SELECT DISTINCT k::bigint FROM " + STORED_ATTRIBUTES + ", jsonb_object_keys(attributes) k")
    List<Long> findUsedAttributes();
}
