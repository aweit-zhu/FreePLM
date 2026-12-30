package com.freeplm.part;

import com.freeplm.part.PartService.PartContent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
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
        DRAFT, IN_REVIEW, PENDING, CURRENT, SUPERSEDED
    }

    record Part(long id, String partNumber, long categoryId, String categoryCode, String categoryName, long uomId,
            String uomCode, String uomName, PartScope scope, LocalDate obsoleteFrom, boolean obsolete, Long createdBy,
            int version) {
    }

    record Revision(long id, long partId, String rev, int iterationNo, String name, String specification,
            PartSource source, JsonNode attributes, RevisionState state, LocalDate effectiveFrom, String changeNote,
            Instant updatedAt, String updatedByName) {

        boolean released() {
            return state != RevisionState.DRAFT && state != RevisionState.IN_REVIEW;
        }

        /** 發行後只以大版次表示。 */
        public String label() {
            return released() ? rev : rev + "." + iterationNo;
        }
    }

    record ProductRef(long id, String code, String name) {
    }

    /** 清單的一列，內容取自最新版次；currentRev 為今天的現行版次。 */
    record PartRow(long id, String partNumber, String name, String specification, String categoryName, String uomCode,
            PartSource source, PartScope scope, String products, String rev, int iterationNo, RevisionState state,
            String currentRev, boolean obsolete, LocalDate obsoleteFrom) {
    }

    /** 皆可省略。state 為 OBSOLETE 時查詢已停用的零件，其他狀態不含已停用。 */
    record PartFilter(String keyword, Long categoryId, PartSource source, PartScope scope, Long productId,
            String state) {
    }

    String PART = """
            SELECT p.id, p.part_number, p.category_id, c.code AS category_code, c.name AS category_name, p.uom_id,
                   u.code AS uom_code, u.name AS uom_name, p.scope, p.obsolete_from,
                   COALESCE(#{today} >= p.obsolete_from, false) AS obsolete, p.created_by, p.version
            FROM part p JOIN part_category c ON c.id = p.category_id JOIN uom u ON u.id = p.uom_id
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
            """ + STATE + """
             AS state
            FROM part_revision r LEFT JOIN app_user u ON u.id = r.updated_by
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
              <if test="f.productId != null">
                AND EXISTS (SELECT 1 FROM part_product x WHERE x.part_id = p.id AND x.product_id = #{f.productId})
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
            SELECT q.*, r.name, r.specification, r.source, r.rev, r.iteration_no,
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
            ORDER BY q.part_number
            </script>
            """)
    List<PartRow> find(@Param("f") PartFilter filter, @Param("today") LocalDate today, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select(PART + "WHERE p.id = #{id}")
    Part findPart(@Param("id") long id, @Param("today") LocalDate today);

    /** 同一零件的修改、歸屬變更與成品指定依序執行。 */
    @Select("SELECT id FROM part WHERE id = #{id} FOR UPDATE")
    Long lockPart(@Param("id") long id);

    @Select(REVISION + "WHERE r.part_id = #{partId} ORDER BY r.rev_seq DESC")
    List<Revision> findRevisions(@Param("partId") long partId, @Param("today") LocalDate today);

    @Select("""
            SELECT d.id, d.code, d.name FROM part_product x JOIN product d ON d.id = x.product_id
            WHERE x.part_id = #{partId} ORDER BY d.code
            """)
    List<ProductRef> findProducts(@Param("partId") long partId);

    @Select("SELECT EXISTS (SELECT 1 FROM part WHERE part_number = #{partNumber})")
    boolean partNumberExists(@Param("partNumber") String partNumber);

    // ---- 異動 ----

    @Select(affectData = true, value = """
            INSERT INTO part (part_number, category_id, uom_id, scope, created_by, updated_by)
            VALUES (#{partNumber}, #{c.categoryId}, #{c.uomId}, #{c.scope}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertPart(@Param("partNumber") String partNumber, @Param("c") PartContent content,
            @Param("actorId") long actorId);

    @Insert("""
            INSERT INTO part_revision (part_id, rev, rev_seq, name, specification, source, attributes, created_by, updated_by)
            VALUES (#{partId}, 'A', 1, #{c.name}, #{c.specification}, #{c.source}, #{attributes}, #{actorId}, #{actorId})
            """)
    void insertFirstRevision(@Param("partId") long partId, @Param("c") PartContent content,
            @Param("attributes") JsonNode attributes, @Param("actorId") long actorId);

    @Update("""
            UPDATE part SET category_id = #{c.categoryId}, uom_id = #{c.uomId}, scope = #{c.scope}, updated_at = now(),
                   updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updatePart(@Param("id") long id, @Param("c") PartContent content, @Param("version") int version,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE part_revision SET name = #{c.name}, specification = #{c.specification}, source = #{c.source},
                   attributes = #{attributes}, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updateRevision(@Param("id") long id, @Param("c") PartContent content, @Param("attributes") JsonNode attributes,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE part SET scope = #{scope}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateScope(@Param("id") long id, @Param("scope") PartScope scope, @Param("version") int version,
            @Param("actorId") long actorId);

    @Delete("DELETE FROM part_product WHERE part_id = #{partId}")
    void deleteProducts(@Param("partId") long partId);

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

    @Select("SELECT DISTINCT attributes ->> #{key} FROM part_revision WHERE attributes ->> #{key} IS NOT NULL")
    List<String> findAttributeValues(@Param("key") String key);

    @Select("SELECT DISTINCT k::bigint FROM part_revision, jsonb_object_keys(attributes) k")
    List<Long> findUsedAttributes();
}
