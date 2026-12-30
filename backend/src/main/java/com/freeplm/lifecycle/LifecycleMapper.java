package com.freeplm.lifecycle;

import com.freeplm.lifecycle.LifecycleService.Phase;
import com.freeplm.lifecycle.LifecycleService.PhaseEntry;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface LifecycleMapper {

    String PHASE = "SELECT p.id, p.code, p.label, p.category, p.requires_ec FROM lifecycle_phase p ";

    @Select(PHASE + """
            JOIN lifecycle_template t ON t.id = p.template_id AND t.status = 'ACTIVE'
            WHERE t.subject = #{kind} ORDER BY p.sort_order
            """)
    List<Phase> findActivePhases(@Param("kind") TeamSubject.Kind kind);

    /** 既有產品或專案目前所在的階段。 */
    @Select(PHASE + """
            JOIN lifecycle_template t ON t.id = p.template_id
            WHERE t.subject = #{kind} AND (EXISTS (SELECT 1 FROM product x WHERE x.phase_id = p.id)
                                           OR EXISTS (SELECT 1 FROM project x WHERE x.phase_id = p.id))
            ORDER BY t.version_no DESC, p.sort_order
            """)
    List<Phase> findOccupiedPhases(@Param("kind") TeamSubject.Kind kind);

    /** 與指定階段屬於同一份設定的所有階段。 */
    @Select(PHASE + """
            WHERE p.template_id = (SELECT template_id FROM lifecycle_phase WHERE id = #{phaseId}) ORDER BY p.sort_order
            """)
    List<Phase> findSiblings(@Param("phaseId") long phaseId);

    @Insert("""
            INSERT INTO phase_history (product_id, project_id, phase_id, form_id)
            VALUES (#{s.productId,jdbcType=BIGINT}, #{s.projectId,jdbcType=BIGINT}, #{phaseId}, #{formId,jdbcType=BIGINT})
            """)
    void insertHistory(@Param("s") TeamSubject subject, @Param("phaseId") long phaseId, @Param("formId") Long formId);

    @Update("""
            UPDATE product SET phase_id = #{phaseId}, updated_at = now(), updated_by = #{actorId,jdbcType=BIGINT}, version = version + 1
            WHERE id = #{id}
            """)
    void updateProductPhase(@Param("id") long id, @Param("phaseId") long phaseId, @Param("actorId") Long actorId);

    @Update("""
            UPDATE project SET phase_id = #{phaseId}, run_state = CASE WHEN #{closed} THEN 'CLOSED' ELSE run_state END,
                   updated_at = now(), updated_by = #{actorId,jdbcType=BIGINT}, version = version + 1
            WHERE id = #{id}
            """)
    void updateProjectPhase(@Param("id") long id, @Param("phaseId") long phaseId, @Param("closed") boolean closed,
            @Param("actorId") Long actorId);

    @Select("SELECT run_state IN ('CLOSED', 'CANCELLED') FROM project WHERE id = #{id}")
    boolean isProjectClosed(@Param("id") long id);

    @Select("""
            SELECT h.id, p.label, h.entered_at, h.form_id, f.form_number
            FROM phase_history h JOIN lifecycle_phase p ON p.id = h.phase_id LEFT JOIN form f ON f.id = h.form_id
            WHERE h.product_id = #{s.productId,jdbcType=BIGINT} OR h.project_id = #{s.projectId,jdbcType=BIGINT}
            ORDER BY h.id DESC
            """)
    List<PhaseEntry> findHistory(@Param("s") TeamSubject subject);

    @Delete("""
            DELETE FROM phase_history
            WHERE product_id = #{s.productId,jdbcType=BIGINT} OR project_id = #{s.projectId,jdbcType=BIGINT}
            """)
    void deleteHistory(@Param("s") TeamSubject subject);
}
