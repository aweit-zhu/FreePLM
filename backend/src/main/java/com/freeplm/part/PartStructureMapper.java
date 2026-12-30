package com.freeplm.part;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 零件主檔的異動所需查詢的 BOM 資料。 */
@Mapper
interface PartStructureMapper {

    /** 零件與其適用產品，共用零件的產品為空。 */
    record ScopeRow(long id, String partNumber, Long productId, String productCode) {
    }

    /** revisionId 為最新版次。 */
    record OwnBom(long id, long revisionId, boolean released) {
    }

    String SCOPE = """
            SELECT p.id, p.part_number, d.id AS product_id, d.code AS product_code
            FROM part p LEFT JOIN part_product x ON x.part_id = p.id LEFT JOIN product d ON d.id = x.product_id
            """;

    @Select("<script>" + SCOPE + """
            WHERE p.id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            ORDER BY p.part_number, d.code
            </script>
            """)
    List<ScopeRow> findScopes(@Param("ids") Collection<Long> ids);

    @Select(SCOPE + """
            WHERE p.id IN (SELECT parent_part_id FROM active_bom_link(#{today}) WHERE part_id = #{partId})
            ORDER BY p.part_number, d.code
            """)
    List<ScopeRow> findParentScopes(@Param("partId") long partId, @Param("today") LocalDate today);

    @Select(SCOPE + """
            WHERE p.id IN (SELECT part_id FROM active_bom_link(#{today}) WHERE parent_part_id = #{partId})
            ORDER BY p.part_number, d.code
            """)
    List<ScopeRow> findChildScopes(@Param("partId") long partId, @Param("today") LocalDate today);

    /** 任何版次的 BOM 使用這個零件的上層料號。 */
    @Select("""
            SELECT DISTINCT p.part_number FROM bom_component c JOIN bom_revision r ON r.id = c.bom_revision_id
            JOIN bom b ON b.id = r.bom_id JOIN part p ON p.id = b.part_id
            WHERE c.part_id = #{partId} ORDER BY p.part_number
            """)
    List<String> findBomsUsing(@Param("partId") long partId);

    @Select("""
            SELECT d.document_number FROM part_document x JOIN document d ON d.id = x.document_id
            WHERE x.part_id = #{partId} ORDER BY d.id
            """)
    List<String> findDocuments(@Param("partId") long partId);

    /** 包含這個零件或它的 BOM 的單據，包含已結束的單據。 */
    @Select("""
            SELECT DISTINCT f.form_number FROM form_subject i JOIN form f ON f.id = i.form_id LEFT JOIN bom b ON b.id = i.bom_id
            WHERE i.part_id = #{partId} OR b.part_id = #{partId} ORDER BY f.form_number
            """)
    List<String> findForms(@Param("partId") long partId);

    @Select("""
            SELECT b.id, r.id AS revision_id, bool_or(r.status = 'RELEASED') OVER () AS released
            FROM bom b JOIN bom_revision r ON r.bom_id = b.id WHERE b.part_id = #{partId} ORDER BY r.rev_seq DESC LIMIT 1
            """)
    OwnBom findOwnBom(@Param("partId") long partId);

    @Delete("DELETE FROM bom_revision WHERE bom_id = #{bomId}")
    void deleteBomRevisions(@Param("bomId") long bomId);

    @Delete("DELETE FROM bom WHERE id = #{bomId}")
    void deleteBom(@Param("bomId") long bomId);
}
