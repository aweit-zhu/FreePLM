package com.freeplm.phase;

import com.freeplm.lifecycle.TeamSubject.Kind;
import com.freeplm.phase.LifecycleConfig.GateConfig;
import com.freeplm.phase.LifecycleConfig.PhaseCategory;
import com.freeplm.phase.LifecycleConfig.PhaseConfig;
import com.freeplm.phase.PhaseMapper.GateKind;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface LifecycleSettingMapper {

    enum TemplateStatus {
        DRAFT, ACTIVE, RETIRED
    }

    /** 每次發布都是一份新的設定，既有產品與專案仍指向原本的階段。 */
    record TemplateRow(long id, int versionNo, Instant updatedAt, int version) {
    }

    record PhaseRow(long id, String code, String label, PhaseCategory category, boolean requiresEc) {
    }

    record GateItemRow(long phaseId, GateKind kind, String checkCode, String description, Long teamRoleId, boolean required) {
    }

    /** 第 1 版一直存在，以它讓同一類設定的修改依序執行。 */
    @Select("SELECT id FROM lifecycle_template WHERE subject = #{kind} AND version_no = 1 FOR UPDATE")
    Long lock(@Param("kind") Kind kind);

    @Select("SELECT id, version_no, updated_at, version FROM lifecycle_template WHERE subject = #{kind} AND status = #{status}")
    TemplateRow find(@Param("kind") Kind kind, @Param("status") TemplateStatus status);

    @Select("SELECT id, code, label, category, requires_ec FROM lifecycle_phase WHERE template_id = #{id} ORDER BY sort_order")
    List<PhaseRow> findPhases(@Param("id") long templateId);

    @Select("""
            SELECT g.phase_id, g.kind, g.check_code, g.description, g.team_role_id, g.is_required AS required
            FROM phase_gate_item g JOIN lifecycle_phase p ON p.id = g.phase_id WHERE p.template_id = #{id} ORDER BY g.sort_order
            """)
    List<GateItemRow> findGates(@Param("id") long templateId);

    /** 各版本用過的階段代碼。 */
    @Select("SELECT DISTINCT p.code FROM lifecycle_phase p JOIN lifecycle_template t ON t.id = p.template_id WHERE t.subject = #{kind}")
    List<String> findCodes(@Param("kind") Kind kind);

    @Select(affectData = true, value = """
            INSERT INTO lifecycle_template (subject, name, version_no, status, created_by, updated_by)
            SELECT subject, name, (SELECT max(version_no) + 1 FROM lifecycle_template WHERE subject = #{kind}), 'DRAFT', #{actorId}, #{actorId}
            FROM lifecycle_template WHERE subject = #{kind} AND status = 'ACTIVE'
            RETURNING id
            """)
    long insertDraft(@Param("kind") Kind kind, @Param("actorId") long actorId);

    @Update("""
            UPDATE lifecycle_template SET version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version}
            """)
    int touch(@Param("id") long id, @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM phase_gate_item WHERE phase_id IN (SELECT id FROM lifecycle_phase WHERE template_id = #{id})")
    void deleteGates(@Param("id") long templateId);

    @Delete("DELETE FROM lifecycle_phase WHERE template_id = #{id}")
    void deletePhases(@Param("id") long templateId);

    @Delete("DELETE FROM lifecycle_template WHERE id = #{id} AND status = 'DRAFT' AND version = #{version}")
    int deleteDraft(@Param("id") long id, @Param("version") int version);

    @Select(affectData = true, value = """
            INSERT INTO lifecycle_phase (template_id, code, label, category, requires_ec, sort_order)
            VALUES (#{id}, #{p.code}, #{p.label}, #{p.category}, #{p.requiresEc}, #{order}) RETURNING id
            """)
    long insertPhase(@Param("id") long templateId, @Param("p") PhaseConfig phase, @Param("order") int order);

    @Insert("""
            INSERT INTO phase_gate_item (phase_id, kind, check_code, description, team_role_id, is_required, sort_order)
            VALUES (#{id}, #{g.kind}, #{g.checkCode,jdbcType=VARCHAR}, #{g.description}, #{g.teamRoleId,jdbcType=BIGINT},
                    #{g.required}, #{order})
            """)
    void insertGate(@Param("id") long phaseId, @Param("g") GateConfig gate, @Param("order") int order);

    @Update("""
            UPDATE lifecycle_template SET status = 'RETIRED', updated_at = now(), updated_by = #{actorId}
            WHERE subject = #{kind} AND status = 'ACTIVE'
            """)
    void retire(@Param("kind") Kind kind, @Param("actorId") long actorId);

    @Update("""
            UPDATE lifecycle_template SET status = 'ACTIVE', version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND status = 'DRAFT' AND version = #{version}
            """)
    int activate(@Param("id") long id, @Param("version") int version, @Param("actorId") long actorId);
}
