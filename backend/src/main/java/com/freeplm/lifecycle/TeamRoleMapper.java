package com.freeplm.lifecycle;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface TeamRoleMapper {

    /** members 為目前擔任這個角色的人次。 */
    record RoleRow(long id, String code, String label, boolean canEdit, boolean canManage, boolean active, boolean builtin,
            int members, int version) {
    }

    String ROLE = """
            SELECT r.id, r.code, r.label, r.can_edit, r.can_manage, r.active, r.is_builtin AS builtin, r.version,
                   (SELECT count(*) FROM team_member m WHERE m.team_role_id = r.id AND m.left_on IS NULL) AS members
            FROM team_role r
            """;

    @Select(ROLE + "ORDER BY r.id")
    List<RoleRow> findAll();

    @Select(ROLE + "WHERE r.id = #{id}")
    RoleRow find(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM team_role WHERE label = #{label} AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})")
    boolean labelExists(@Param("label") String label, @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO team_role (code, label, can_edit, can_manage, created_by, updated_by)
            VALUES (#{code}, #{label}, #{canEdit}, #{canManage}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insert(@Param("code") String code, @Param("label") String label, @Param("canEdit") boolean canEdit,
            @Param("canManage") boolean canManage, @Param("actorId") long actorId);

    @Update("""
            UPDATE team_role SET label = #{label}, can_edit = #{canEdit}, can_manage = #{canManage}, active = #{active},
                   version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("label") String label, @Param("canEdit") boolean canEdit,
            @Param("canManage") boolean canManage, @Param("active") boolean active, @Param("version") int version,
            @Param("actorId") long actorId);

    @Delete("DELETE FROM team_role WHERE id = #{id} AND version = #{version}")
    int delete(@Param("id") long id, @Param("version") int version);

    /** 使用中的設定裡需要這個角色的地方；停用後這些設定會找不到人處理。 */
    @Select("""
            SELECT DISTINCT v.name || ' 的簽核流程' FROM approval_step_assignee a
            JOIN approval_template_step s ON s.id = a.template_step_id
            JOIN approval_template t ON t.id = s.template_id AND t.status = 'ACTIVE'
            JOIN form_type_version v ON v.form_type_id = t.form_type_id AND v.status = 'ACTIVE'
            WHERE a.team_role_id = #{id}
            UNION
            SELECT v.name || ' 的手動切換' FROM form_transition x
            JOIN form_type_version v ON v.id = x.type_version_id AND v.status = 'ACTIVE'
            WHERE x.allowed_team_role_id = #{id}
            UNION
            SELECT CASE t.subject WHEN 'PRODUCT' THEN '產品' ELSE '專案' END || '「' || p.label || '」階段的檢查項目'
            FROM phase_gate_item g JOIN lifecycle_phase p ON p.id = g.phase_id
            JOIN lifecycle_template t ON t.id = p.template_id AND t.status = 'ACTIVE'
            WHERE g.team_role_id = #{id}
            ORDER BY 1
            """)
    List<String> findUses(@Param("id") long id);
}
