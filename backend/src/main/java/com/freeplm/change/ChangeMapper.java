package com.freeplm.change;

import com.freeplm.form.StateCategory;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.version.VersionKind;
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

/** 發行類單據的專屬內容與受影響項目，以及跨項目檢查所需的查詢。 */
@Mapper
interface ChangeMapper {

    enum Action {
        RELEASE("發行"), REVISE("改版"), OBSOLETE("停用");

        final String label;

        Action(String label) {
            this.label = label;
        }
    }

    enum StockDisposition {
        USE_UP("用完為止"), REWORK("重工"), SCRAP("報廢"), NO_IMPACT("不影響");

        final String label;

        StockDisposition(String label) {
            this.label = label;
        }
    }

    record ChangeForm(long id, String formNumber, String typeCode, StateCategory category, String stateLabel, long ownerId,
            String ownerName, Long productId, Long projectId, String description, LocalDate plannedEffectiveDate,
            LocalDate effectiveDate) {

        ChangeType type() {
            return ChangeType.of(typeCode);
        }

        TeamSubject team() {
            return new TeamSubject(productId, projectId);
        }
    }

    /** revisionId 為本單處理的草稿版次；停用，或改版的草稿已刪除時為 null。name 取自最新版次。 */
    record Item(long id, long formId, VersionKind kind, long subjectId, String number, String name, Action action, Long revisionId,
            StockDisposition stockDisposition, boolean active, JsonNode diffSnapshot) {

        /** 訊息中的稱呼。 */
        String label() {
            return kind == VersionKind.BOM ? number + " 的 BOM" : number;
        }
    }

    record ProductRef(long id, String code, String name) {
    }

    /** BOM 的上層零件、子零件或替代料。effective 代表在指定日期已有生效版次。 */
    record BomPart(long id, String partNumber, LocalDate obsoleteFrom, boolean effective) {
    }

    record BomRef(long id, String partNumber) {
    }

    // ---- 單據 ----

    @Select("""
            SELECT f.id, f.form_number, t.code AS type_code, s.category, s.label AS state_label, f.owner_id,
                   u.display_name AS owner_name, f.product_id, f.project_id, r.description, r.planned_effective_date, r.effective_date
            FROM release_form r JOIN form f ON f.id = r.form_id JOIN form_type_version v ON v.id = f.type_version_id
            JOIN form_type t ON t.id = v.form_type_id JOIN app_user u ON u.id = f.owner_id
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE r.form_id = #{id}
            """)
    ChangeForm findForm(@Param("id") long id);

    @Select("SELECT id FROM form WHERE id = #{id} FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockForm(@Param("id") long id);

    @Insert("""
            INSERT INTO release_form (form_id, description, planned_effective_date)
            VALUES (#{id}, #{description}, #{date,jdbcType=DATE})
            ON CONFLICT (form_id) DO UPDATE SET description = EXCLUDED.description,
                planned_effective_date = EXCLUDED.planned_effective_date
            """)
    void saveForm(@Param("id") long id, @Param("description") String description, @Param("date") LocalDate plannedDate);

    @Update("UPDATE release_form SET effective_date = #{date}, released_at = now() WHERE form_id = #{id}")
    void markReleased(@Param("id") long formId, @Param("date") LocalDate date);

    // ---- 項目 ----

    String ITEM = """
            SELECT i.id, i.form_id, CASE WHEN i.part_id IS NOT NULL THEN 'PART' WHEN i.bom_id IS NOT NULL THEN 'BOM'
                        ELSE 'DOCUMENT' END AS kind,
                   COALESCE(i.part_id, i.bom_id, i.document_id) AS subject_id,
                   COALESCE(p.part_number, d.document_number) AS number, COALESCE(pr.name, dr.name) AS name, i.action,
                   COALESCE(i.part_revision_id, i.bom_revision_id, i.document_revision_id) AS revision_id,
                   i.stock_disposition, i.active, i.diff_snapshot
            FROM form_item i LEFT JOIN bom b ON b.id = i.bom_id LEFT JOIN part p ON p.id = COALESCE(i.part_id, b.part_id)
            LEFT JOIN document d ON d.id = i.document_id
            LEFT JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) pr ON true
            LEFT JOIN LATERAL (SELECT name FROM document_revision WHERE document_id = d.id ORDER BY rev_seq DESC LIMIT 1) dr
                ON true
            """;

    @Select(ITEM + "WHERE i.form_id = #{formId} ORDER BY i.id")
    List<Item> findItems(@Param("formId") long formId);

    @Insert("""
            INSERT INTO form_item (form_id, ${k.subject}, action, ${k.column})
            VALUES (#{formId}, #{subjectId}, #{action}, #{revisionId,jdbcType=BIGINT})
            """)
    void insertItem(@Param("formId") long formId, @Param("k") VersionKind kind, @Param("subjectId") long subjectId,
            @Param("action") Action action, @Param("revisionId") Long revisionId);

    @Delete("DELETE FROM form_item WHERE id = #{id}")
    void deleteItem(@Param("id") long id);

    @Update("UPDATE form_item SET stock_disposition = #{stock,jdbcType=VARCHAR} WHERE id = #{id}")
    void updateStock(@Param("id") long id, @Param("stock") StockDisposition stock);

    /** 單據發行、否決或取消後不再占用項目。 */
    @Update("UPDATE form_item SET active = false WHERE form_id = #{formId}")
    void deactivateItems(@Param("formId") long formId);

    @Update("UPDATE form_item SET diff_snapshot = #{diff} WHERE id = #{id}")
    void saveDiff(@Param("id") long id, @Param("diff") JsonNode diff);

    // ---- 必須走 EC ----

    /**
     * 項目相關且處於「必須走 EC」階段的產品：由項目的零件沿現行與已排定生效的 BOM（含替代料）向上，
     * 找出是產品成品的零件。以 UNION 去除重複，因此共用零件只走訪一次。
     */
    @Select("""
            <script>
            WITH RECURSIVE up AS (
                <choose>
                  <when test="kind.name() == 'PART'">SELECT #{id}::bigint AS part_id</when>
                  <when test="kind.name() == 'BOM'">SELECT part_id FROM bom WHERE id = #{id}</when>
                  <otherwise>SELECT part_id FROM part_document WHERE document_id = #{id}</otherwise>
                </choose>
                UNION
                SELECT l.parent_part_id FROM up JOIN active_bom_link(#{today}) l ON l.part_id = up.part_id
                JOIN bom_revision r ON r.id = l.bom_revision_id AND r.status = 'RELEASED')
            SELECT d.id, d.code, d.name FROM product d JOIN lifecycle_phase h ON h.id = d.phase_id AND h.requires_ec
            WHERE d.id IN (SELECT i.product_id FROM product_item i JOIN up USING (part_id)) ORDER BY d.code
            </script>
            """)
    List<ProductRef> findEcProducts(@Param("kind") VersionKind kind, @Param("id") long subjectId, @Param("today") LocalDate today);

    // ---- 跨項目檢查 ----

    @Select("""
            SELECT p.id, p.part_number, p.obsolete_from, EXISTS (SELECT 1 FROM part_revision r WHERE r.part_id = p.id
                       AND r.status = 'RELEASED' AND r.effective_from <= #{date}) AS effective
            FROM part p WHERE p.id IN (
                SELECT b.part_id FROM bom_revision r JOIN bom b ON b.id = r.bom_id WHERE r.id = #{revisionId}
                UNION SELECT part_id FROM bom_component WHERE bom_revision_id = #{revisionId})
            ORDER BY p.part_number
            """)
    List<BomPart> findBomParts(@Param("revisionId") long bomRevisionId, @Param("date") LocalDate date);

    /** 逐階展開後，在指定日期沒有生效 BOM 的自製零件。同單發行或改版的 BOM 視為已有。 */
    @Select("""
            WITH RECURSIVE current AS MATERIALIZED (SELECT part_id, id FROM bom_revision_at(#{date}, false)),
            down AS (
                SELECT part_id FROM bom_component WHERE bom_revision_id = #{revisionId}
                UNION
                SELECT c.part_id FROM down d JOIN current b ON b.part_id = d.part_id JOIN bom_component c ON c.bom_revision_id = b.id)
            SELECT p.part_number FROM down JOIN part p ON p.id = down.part_id
            JOIN part_revision_at(#{date}, true) a ON a.part_id = p.id
            JOIN part_revision r ON r.id = a.id AND r.source = 'MAKE'
            WHERE NOT EXISTS (SELECT 1 FROM current b WHERE b.part_id = p.id)
              AND NOT EXISTS (SELECT 1 FROM form_item i JOIN bom b ON b.id = i.bom_id
                              WHERE i.form_id = #{formId} AND i.action <> 'OBSOLETE' AND b.part_id = p.id)
            ORDER BY p.part_number
            """)
    List<String> findPartsWithoutBom(@Param("formId") long formId, @Param("revisionId") long bomRevisionId, @Param("date") LocalDate date);

    /** 指定日期當天或之後仍有效，且使用這個零件的 BOM。 */
    @Select("""
            SELECT DISTINCT b.id, p.part_number FROM active_bom_link(#{date}) l
            JOIN bom_revision r ON r.id = l.bom_revision_id AND r.status = 'RELEASED'
            JOIN bom b ON b.id = r.bom_id JOIN part p ON p.id = b.part_id
            WHERE l.part_id = #{partId} ORDER BY p.part_number
            """)
    List<BomRef> findBomsUsing(@Param("partId") long partId, @Param("date") LocalDate date);

    /** 零件還沒有 BOM 時為 null。 */
    @Select("SELECT id FROM bom WHERE part_id = #{partId}")
    Long findBomOf(@Param("partId") long partId);

    // ---- 流程條件 ----

    /** 項目中是否有指定來源的零件，以最新版次判斷。 */
    @Select("""
            SELECT EXISTS (SELECT 1 FROM form_item i JOIN LATERAL (SELECT source FROM part_revision WHERE part_id = i.part_id
                ORDER BY rev_seq DESC LIMIT 1) r ON true WHERE i.form_id = #{formId} AND r.source = #{source})
            """)
    boolean hasPartFrom(@Param("formId") long formId, @Param("source") String source);
}
