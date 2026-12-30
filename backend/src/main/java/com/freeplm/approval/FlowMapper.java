package com.freeplm.approval;

import com.freeplm.approval.Flow.Mode;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.Flow.WaitMode;
import java.time.Instant;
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
interface FlowMapper {

    enum FlowStatus {
        DRAFT, ACTIVE, RETIRED
    }

    record FlowRow(long id, long formTypeId, int versionNo, FlowStatus status, Instant publishedAt, int version) {
    }

    record StepRow(long id, String stepKey, String name, StepKind kind, Mode mode, String handlerCode, Long endpointId,
            WaitMode waitMode, int dueDays, JsonNode condition) {
    }

    record AssigneeRow(long templateStepId, Long teamRoleId, Long userId, String userName) {
    }

    String FLOW = "SELECT id, form_type_id, version_no, status, published_at, version FROM approval_template ";

    @Select(FLOW + "WHERE status <> 'RETIRED'")
    List<FlowRow> findCurrent();

    @Select(FLOW + "WHERE form_type_id = #{typeId} AND status = #{status}")
    FlowRow find(@Param("typeId") long typeId, @Param("status") FlowStatus status);

    @Select("""
            SELECT id, step_key, name, kind, mode, handler_code, endpoint_id, wait_mode, due_days, condition
            FROM approval_template_step WHERE template_id = #{id} ORDER BY step_no
            """)
    List<StepRow> findSteps(@Param("id") long templateId);

    @Select("""
            SELECT a.template_step_id, a.team_role_id, a.user_id, u.display_name AS user_name
            FROM approval_step_assignee a JOIN approval_template_step s ON s.id = a.template_step_id
            LEFT JOIN app_user u ON u.id = a.user_id WHERE s.template_id = #{id} ORDER BY a.id
            """)
    List<AssigneeRow> findAssignees(@Param("id") long templateId);

    @Select(affectData = true, value = """
            INSERT INTO approval_template (form_type_id, version_no, status, created_by, updated_by)
            SELECT #{typeId}, COALESCE(max(version_no), 0) + 1, 'DRAFT', #{actorId}, #{actorId}
            FROM approval_template WHERE form_type_id = #{typeId}
            RETURNING id
            """)
    @Options(flushCache = FlushCachePolicy.TRUE)
    long insertDraft(@Param("typeId") long typeId, @Param("actorId") long actorId);

    @Update("""
            UPDATE approval_template SET version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version} AND status = 'DRAFT'
            """)
    int touchDraft(@Param("id") long id, @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM approval_template_step WHERE template_id = #{id}")
    void deleteSteps(@Param("id") long templateId);

    @Delete("DELETE FROM approval_template WHERE id = #{id} AND version = #{version} AND status = 'DRAFT'")
    int deleteDraft(@Param("id") long id, @Param("version") int version);

    @Select(affectData = true, value = """
            INSERT INTO approval_template_step (template_id, step_no, step_key, name, kind, mode, handler_code, endpoint_id,
                                                wait_mode, due_days, condition)
            VALUES (#{templateId}, #{no}, #{s.key}, #{s.name}, #{s.kind}, #{s.mode,jdbcType=VARCHAR},
                    #{s.handler,jdbcType=VARCHAR}, #{s.endpointId,jdbcType=BIGINT}, #{s.waitMode,jdbcType=VARCHAR},
                    #{s.dueDays}, #{condition,jdbcType=OTHER})
            RETURNING id
            """)
    long insertStep(@Param("templateId") long templateId, @Param("no") int no, @Param("s") Step step,
            @Param("condition") JsonNode condition);

    @Insert("""
            INSERT INTO approval_step_assignee (template_step_id, team_role_id, user_id)
            VALUES (#{stepId}, #{roleId,jdbcType=BIGINT}, #{userId,jdbcType=BIGINT})
            """)
    void insertAssignee(@Param("stepId") long stepId, @Param("roleId") Long roleId, @Param("userId") Long userId);

    @Update("UPDATE approval_template SET status = 'RETIRED' WHERE form_type_id = #{typeId} AND status = 'ACTIVE'")
    void retire(@Param("typeId") long typeId);

    @Update("""
            UPDATE approval_template SET status = 'ACTIVE', published_at = now(), published_by = #{actorId}
            WHERE id = #{id} AND version = #{version} AND status = 'DRAFT'
            """)
    int activate(@Param("id") long id, @Param("version") int version, @Param("actorId") long actorId);

    @Select("SELECT EXISTS (SELECT 1 FROM app_user WHERE id = #{id} AND active)")
    boolean userActive(@Param("id") long id);
}
