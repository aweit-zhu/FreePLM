package com.freeplm.ecr;

import com.freeplm.version.VersionKind;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** ECR 的專屬內容與受影響項目。 */
@Mapper
interface EcrMapper {

    record EcrRow(String reasonType, String problem, String proposal, String urgency, String impactCost, String impactStock,
            String impactSchedule, String impactQuality) {
    }

    /** ECR 目前歸屬的 ECN。 */
    record EcnRef(long id, String formNumber) {
    }

    /** name 取自最新版次；BOM 為上層零件的料號與名稱。 */
    record Item(long id, VersionKind kind, long subjectId, String number, String name, String note) {

        /** 訊息中的稱呼。 */
        String label() {
            return kind == VersionKind.BOM ? number + " 的 BOM" : number;
        }
    }

    // ---- 專屬內容 ----

    @Select("""
            SELECT reason_type, problem, proposal, urgency, impact_cost, impact_stock, impact_schedule, impact_quality
            FROM ecr WHERE form_id = #{id}
            """)
    EcrRow find(@Param("id") long formId);

    @Insert("""
            INSERT INTO ecr (form_id, reason_type, problem, proposal, urgency, impact_cost, impact_stock, impact_schedule,
                             impact_quality)
            VALUES (#{id}, #{e.reasonType}, #{e.problem}, #{e.proposal}, #{e.urgency}, #{e.impactCost}, #{e.impactStock},
                    #{e.impactSchedule}, #{e.impactQuality})
            ON CONFLICT (form_id) DO UPDATE SET reason_type = EXCLUDED.reason_type, problem = EXCLUDED.problem,
                proposal = EXCLUDED.proposal, urgency = EXCLUDED.urgency, impact_cost = EXCLUDED.impact_cost,
                impact_stock = EXCLUDED.impact_stock, impact_schedule = EXCLUDED.impact_schedule,
                impact_quality = EXCLUDED.impact_quality
            """)
    void save(@Param("id") long formId, @Param("e") EcrRow ecr);

    @Select("SELECT f.id, f.form_number FROM ecr e JOIN form f ON f.id = e.ecn_id WHERE e.form_id = #{id}")
    EcnRef findEcn(@Param("id") long formId);

    @Update("UPDATE ecr SET ecn_id = #{ecnId,jdbcType=BIGINT} WHERE form_id = #{id}")
    void updateEcn(@Param("id") long formId, @Param("ecnId") Long ecnId);

    // ---- 受影響項目 ----

    @Select("""
            SELECT i.id, CASE WHEN i.part_id IS NOT NULL THEN 'PART' WHEN i.bom_id IS NOT NULL THEN 'BOM'
                        ELSE 'DOCUMENT' END AS kind,
                   COALESCE(i.part_id, i.bom_id, i.document_id) AS subject_id,
                   COALESCE(p.part_number, d.document_number) AS number, COALESCE(pr.name, dr.name) AS name, i.note
            FROM ecr_item i LEFT JOIN bom b ON b.id = i.bom_id LEFT JOIN part p ON p.id = COALESCE(i.part_id, b.part_id)
            LEFT JOIN document d ON d.id = i.document_id
            LEFT JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) pr ON true
            LEFT JOIN LATERAL (SELECT name FROM document_revision WHERE document_id = d.id ORDER BY rev_seq DESC LIMIT 1) dr
                ON true
            WHERE i.ecr_id = #{id} ORDER BY i.id
            """)
    List<Item> findItems(@Param("id") long formId);

    @Insert("INSERT INTO ecr_item (ecr_id, ${k.subject}, note) VALUES (#{id}, #{subjectId}, #{note})")
    void insertItem(@Param("id") long formId, @Param("k") VersionKind kind, @Param("subjectId") long subjectId,
            @Param("note") String note);

    @Update("UPDATE ecr_item SET note = #{note} WHERE id = #{id}")
    void updateNote(@Param("id") long itemId, @Param("note") String note);

    @Delete("DELETE FROM ecr_item WHERE id = #{id}")
    void deleteItem(@Param("id") long itemId);

    /** 受影響零件中是否有指定來源的零件，以最新版次判斷。 */
    @Select("""
            SELECT EXISTS (SELECT 1 FROM ecr_item i JOIN LATERAL (SELECT source FROM part_revision WHERE part_id = i.part_id
                ORDER BY rev_seq DESC LIMIT 1) r ON true WHERE i.ecr_id = #{id} AND r.source = #{source})
            """)
    boolean hasPartFrom(@Param("id") long formId, @Param("source") String source);
}
