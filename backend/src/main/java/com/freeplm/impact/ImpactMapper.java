package com.freeplm.impact;

import com.freeplm.impact.ImpactService.ProductRef;
import com.freeplm.impact.ImpactService.Upper;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface ImpactMapper {

    /**
     * affected 為受影響的零件：項目本身、BOM 的上層零件，以及文件關聯的零件。up 由此沿草稿、現行與已排定生效的
     * BOM（含替代料）向上，以 UNION 去除重複，因此共用零件只走訪一次。
     */
    String UP = """
            WITH RECURSIVE affected AS (
                SELECT COALESCE(i.part_id, b.part_id, x.part_id) AS part_id
                FROM form_subject i LEFT JOIN bom b ON b.id = i.bom_id LEFT JOIN part_document x ON x.document_id = i.document_id
                WHERE i.form_id = #{id}),
            up AS (
                SELECT l.parent_part_id, l.part_id, l.bom_revision_id FROM affected a
                JOIN active_bom_link(#{today}) l ON l.part_id = a.part_id
                UNION
                SELECT l.parent_part_id, l.part_id, l.bom_revision_id FROM up
                JOIN active_bom_link(#{today}) l ON l.part_id = up.parent_part_id)
            """;

    @Select(UP + """
            SELECT p.id AS part_id, p.part_number, n.name, string_agg(DISTINCT u.via, '、' ORDER BY u.via) AS via,
                   (SELECT string_agg(d.code, '、' ORDER BY d.code) FROM product_item t JOIN product d ON d.id = t.product_id
                    WHERE t.part_id = p.id) AS products, bool_and(u.draft) AS draft_only
            FROM (SELECT up.parent_part_id AS part_id, c.part_number::text AS via, r.status <> 'RELEASED' AS draft
                  FROM up JOIN part c ON c.id = up.part_id JOIN bom_revision r ON r.id = up.bom_revision_id
                  UNION ALL
                  SELECT x.part_id, d.document_number::text, false FROM form_subject i JOIN document d ON d.id = i.document_id
                  JOIN part_document x ON x.document_id = d.id WHERE i.form_id = #{id}) u
            JOIN part p ON p.id = u.part_id
            JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) n ON true
            GROUP BY p.id, p.part_number, n.name ORDER BY p.part_number
            """)
    List<Upper> findUppers(@Param("id") long formId, @Param("today") LocalDate today);

    /** 受影響零件本身或任何一階上層是其成品或專用零件的產品。 */
    @Select(UP + """
            , involved AS (SELECT parent_part_id AS part_id FROM up UNION SELECT part_id FROM affected)
            SELECT id, code, name FROM product WHERE id IN (
                SELECT product_id FROM product_item JOIN involved USING (part_id)
                UNION SELECT product_id FROM part_product JOIN involved USING (part_id))
            ORDER BY code
            """)
    List<ProductRef> findProducts(@Param("id") long formId, @Param("today") LocalDate today);
}
