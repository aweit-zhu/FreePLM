package com.freeplm.bom;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import tools.jackson.databind.JsonNode;

/** 多階展開、反查與版次的對應。 */
@Mapper
interface StructureMapper {

    /**
     * 展開結果的一列，依階層順序排列，level 0 為查詢的零件。partVersion 為 null 代表沒有有效版次；
     * bomVersion 為 null 代表沒有下階。totalQuantity 為每 1 個最上層零件的用量，尚未四捨五入。
     */
    record ExpandRow(int level, long partId, String partNumber, String name, String uomCode, String partVersion,
            boolean partReleased, Long bomId, String bomVersion, boolean bomReleased, Integer baseQuantity,
            Integer lineNo, BigDecimal quantity, BigDecimal totalQuantity, String referenceDesignator, String remark,
            JsonNode attributes, boolean obsolete, JsonNode substitutes) {
    }

    /** childId 的一個使用處。同一份 BOM 可能同時有現行與草稿版次，分開列出。 */
    record UsageRow(long childId, long partId, String partNumber, String name, long bomId, String version,
            String state, BigDecimal quantity, int baseQuantity, boolean substitute, String productItemOf) {
    }

    record ProductRef(long id, String code, String name) {
    }

    record RevisionSide(long id, long partId, String version, boolean released, LocalDate effectiveFrom) {
    }

    /** files 為檔名，以頓號分隔。 */
    record DocumentSide(long id, String documentNumber, String name, String version, boolean released, String files) {
    }

    record BomSide(long id, String version, boolean released) {
    }

    String VERSION = "CASE WHEN r.status = 'RELEASED' THEN r.rev ELSE r.rev || '.' || r.iteration_no END";

    /**
     * 累計用量以分子與分母分別相乘，最後才相除，避免逐階的誤差。
     * 大型結構有上萬列，因此明確指定欄位對應；自動對應會在每一列重新比對欄位名稱，展開時間多出數倍。
     */
    @Select("""
            WITH RECURSIVE tree AS (
                SELECT 0 AS level, #{partId}::bigint AS part_id, ARRAY[]::int[] AS sort, ARRAY[#{partId}::bigint] AS path,
                       NULL::bigint AS line_id, 1::numeric AS numerator, 1::numeric AS denominator
                UNION ALL
                SELECT t.level + 1, l.child_part_id, t.sort || l.line_no, t.path || l.child_part_id, l.id,
                       t.numerator * l.quantity, t.denominator * b.base_quantity
                FROM tree t JOIN bom_revision_at(#{date}, #{working}) b ON b.part_id = t.part_id
                JOIN bom_line l ON l.bom_revision_id = b.id
                WHERE NOT l.child_part_id = ANY(t.path))
            SELECT t.level, t.part_id, p.part_number, COALESCE(r.name, n.name) AS name, u.code AS uom_code,
            """ + VERSION + """
             AS part_version, COALESCE(r.status = 'RELEASED', false) AS part_released, b.bom_id,
                   CASE WHEN b.status = 'RELEASED' THEN b.rev ELSE b.rev || '.' || b.iteration_no END AS bom_version,
                   COALESCE(b.status = 'RELEASED', false) AS bom_released, b.base_quantity,
                   l.line_no, l.quantity, t.numerator / t.denominator AS total_quantity,
                   l.reference_designator, l.remark, l.attributes,
                   COALESCE(p.obsolete_from <= #{date}, false) AS obsolete,
                   (SELECT jsonb_agg(jsonb_build_object('partId', s.substitute_part_id, 'partNumber', sp.part_number,
                               'name', sn.name, 'quantity', s.quantity) ORDER BY s.priority)
                    FROM bom_substitute s JOIN part sp ON sp.id = s.substitute_part_id
                    JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = sp.id ORDER BY rev_seq DESC LIMIT 1) sn ON true
                    WHERE s.bom_line_id = l.id) AS substitutes
            FROM tree t JOIN part p ON p.id = t.part_id JOIN uom u ON u.id = p.uom_id
            JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) n ON true
            LEFT JOIN part_revision_at(#{date}, #{working}) r ON r.part_id = p.id
            LEFT JOIN bom_revision_at(#{date}, #{working}) b ON b.part_id = p.id
            LEFT JOIN bom_line l ON l.id = t.line_id
            ORDER BY t.sort
            """)
    @ConstructorArgs({
            @Arg(name = "level", column = "level", javaType = int.class),
            @Arg(name = "partId", column = "part_id", javaType = long.class),
            @Arg(name = "partNumber", column = "part_number", javaType = String.class),
            @Arg(name = "name", column = "name", javaType = String.class),
            @Arg(name = "uomCode", column = "uom_code", javaType = String.class),
            @Arg(name = "partVersion", column = "part_version", javaType = String.class),
            @Arg(name = "partReleased", column = "part_released", javaType = boolean.class),
            @Arg(name = "bomId", column = "bom_id", javaType = Long.class),
            @Arg(name = "bomVersion", column = "bom_version", javaType = String.class),
            @Arg(name = "bomReleased", column = "bom_released", javaType = boolean.class),
            @Arg(name = "baseQuantity", column = "base_quantity", javaType = Integer.class),
            @Arg(name = "lineNo", column = "line_no", javaType = Integer.class),
            @Arg(name = "quantity", column = "quantity", javaType = BigDecimal.class),
            @Arg(name = "totalQuantity", column = "total_quantity", javaType = BigDecimal.class),
            @Arg(name = "referenceDesignator", column = "reference_designator", javaType = String.class),
            @Arg(name = "remark", column = "remark", javaType = String.class),
            @Arg(name = "attributes", column = "attributes", javaType = JsonNode.class),
            @Arg(name = "obsolete", column = "obsolete", javaType = boolean.class),
            @Arg(name = "substitutes", column = "substitutes", javaType = JsonNode.class)
    })
    List<ExpandRow> expand(@Param("partId") long partId, @Param("date") LocalDate date,
            @Param("working") boolean working);

    /** 使用關係去除重複，因此同一個上層只列出一次，也不會因循環而無限展開。 */
    String UP = """
            WITH RECURSIVE up AS (
                SELECT * FROM active_bom_link(#{today}) WHERE part_id = #{partId}
                UNION
                SELECT l.* FROM up JOIN active_bom_link(#{today}) l ON l.part_id = up.parent_part_id WHERE #{multi})
            """;

    @Select(UP + """
            SELECT up.part_id AS child_id, p.id AS part_id, p.part_number, n.name, r.bom_id,
            """ + VERSION + """
             AS version,
                   CASE WHEN r.status <> 'RELEASED' THEN r.status WHEN r.effective_from > #{today} THEN 'PENDING'
                        ELSE 'CURRENT' END AS state,
                   up.quantity, r.base_quantity, up.is_substitute AS substitute, d.code AS product_item_of
            FROM up JOIN part p ON p.id = up.parent_part_id JOIN bom_revision r ON r.id = up.bom_revision_id
            JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) n ON true
            LEFT JOIN product_item i ON i.part_id = p.id LEFT JOIN product d ON d.id = i.product_id
            ORDER BY p.part_number, r.rev_seq, up.is_substitute
            """)
    List<UsageRow> findUsages(@Param("partId") long partId, @Param("today") LocalDate today,
            @Param("multi") boolean multi);

    /** 零件本身或任何一階上層是其成品或專用零件的產品。 */
    @Select(UP + """
            , involved AS (SELECT parent_part_id AS part_id FROM up UNION SELECT #{partId}::bigint)
            SELECT id, code, name FROM product WHERE id IN (
                SELECT product_id FROM product_item JOIN involved USING (part_id)
                UNION SELECT product_id FROM part_product JOIN involved USING (part_id))
            ORDER BY code
            """)
    List<ProductRef> findAffectedProducts(@Param("partId") long partId, @Param("today") LocalDate today,
            @Param("multi") boolean multi);

    @Select("SELECT EXISTS (SELECT 1 FROM part WHERE id = #{id})")
    boolean partExists(@Param("id") long id);

    @Select("SELECT r.id, r.part_id, " + VERSION + """
             AS version, r.status = 'RELEASED' AS released, r.effective_from
            FROM part_revision r WHERE r.id = #{id}
            """)
    RevisionSide findPartRevision(@Param("id") long id);

    /** 關聯文件在指定日期有效的版次，或 working 時最新的已入庫版次。 */
    @Select("SELECT r.document_id AS id, d.document_number, r.name, " + VERSION + """
             AS version, r.status = 'RELEASED' AS released,
                   (SELECT string_agg(s.original_name, '、' ORDER BY f.sort_order) FROM document_file f
                    JOIN stored_file s ON s.id = f.stored_file_id WHERE f.document_revision_id = r.id) AS files
            FROM document_revision_at(#{date}, #{working}) r JOIN document d ON d.id = r.document_id
            JOIN part_document x ON x.document_id = d.id WHERE x.part_id = #{partId} ORDER BY d.id
            """)
    List<DocumentSide> findDocumentsAt(@Param("partId") long partId, @Param("date") LocalDate date,
            @Param("working") boolean working);

    @Select("SELECT r.id, " + VERSION + """
             AS version, r.status = 'RELEASED' AS released
            FROM bom_revision_at(#{date}, #{working}) r WHERE r.part_id = #{partId}
            """)
    BomSide findBomRevisionAt(@Param("partId") long partId, @Param("date") LocalDate date,
            @Param("working") boolean working);
}
