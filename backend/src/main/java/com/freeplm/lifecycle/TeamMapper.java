package com.freeplm.lifecycle;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface TeamMapper {

    record TeamRole(long id, String code, String label, boolean canEdit, boolean canManage, boolean active) {
    }

    record Member(long id, long userId, String username, String displayName, boolean userActive, long teamRoleId,
            String roleCode, String roleLabel, LocalDate joinedOn, LocalDate leftOn) {
    }

    record PersonRow(String displayName, boolean active) {
    }

    record UserTeamRow(long userId, String code, String name, String roleLabel) {
    }

    String IN_TEAM = " (m.product_id = #{s.productId,jdbcType=BIGINT} OR m.project_id = #{s.projectId,jdbcType=BIGINT}) ";

    @Select("SELECT code FROM product WHERE id = #{id}")
    String findProductCode(@Param("id") long id);

    @Select("SELECT code FROM project WHERE id = #{id}")
    String findProjectCode(@Param("id") long id);

    /** 同一團隊的成員異動依序執行，避免兩位經理同時移除對方。 */
    @Select("SELECT code FROM product WHERE id = #{id} FOR UPDATE")
    String lockProduct(@Param("id") long id);

    @Select("SELECT code FROM project WHERE id = #{id} FOR UPDATE")
    String lockProject(@Param("id") long id);

    @Select("SELECT id, code, label, can_edit, can_manage, active FROM team_role ORDER BY id")
    List<TeamRole> findRoles();

    @Select("""
            SELECT m.id, m.user_id, u.username, u.display_name, u.active AS user_active, m.team_role_id,
                   r.code AS role_code, r.label AS role_label, m.joined_on, m.left_on
            FROM team_member m JOIN app_user u ON u.id = m.user_id JOIN team_role r ON r.id = m.team_role_id
            WHERE""" + IN_TEAM + "ORDER BY m.left_on DESC NULLS FIRST, r.id, m.id")
    List<Member> findMembers(@Param("s") TeamSubject team);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM team_member m JOIN team_role r ON r.id = m.team_role_id
                           WHERE m.user_id = #{userId} AND m.left_on IS NULL AND r.can_manage AND r.active AND"""
            + IN_TEAM + ")")
    boolean isManager(@Param("s") TeamSubject team, @Param("userId") long userId);

    @Select("SELECT display_name, active FROM app_user WHERE id = #{id}")
    PersonRow findPerson(@Param("id") long id);

    @Select(affectData = true, value = """
            INSERT INTO team_member (product_id, project_id, user_id, team_role_id, joined_on, created_by, updated_by)
            VALUES (#{s.productId,jdbcType=BIGINT}, #{s.projectId,jdbcType=BIGINT}, #{userId}, #{roleId}, #{date},
                    #{actorId}, #{actorId})
            RETURNING id
            """)
    long insertMember(@Param("s") TeamSubject team, @Param("userId") long userId, @Param("roleId") long roleId,
            @Param("date") LocalDate date, @Param("actorId") long actorId);

    @Update("""
            UPDATE team_member SET left_on = #{date}, updated_at = now(), updated_by = #{actorId} WHERE id = #{id}
            """)
    void leave(@Param("id") long id, @Param("date") LocalDate date, @Param("actorId") long actorId);

    @Delete("DELETE FROM team_member m WHERE" + IN_TEAM)
    void deleteMembers(@Param("s") TeamSubject team);

    @Select("""
            <script>
            SELECT m.user_id, COALESCE(p.code, j.code) AS code, COALESCE(p.name, j.name) AS name, r.label AS role_label
            FROM team_member m JOIN team_role r ON r.id = m.team_role_id
            LEFT JOIN product p ON p.id = m.product_id LEFT JOIN project j ON j.id = m.project_id
            WHERE m.left_on IS NULL
              AND m.user_id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            ORDER BY m.product_id NULLS LAST, m.project_id, r.id
            </script>
            """)
    List<UserTeamRow> findTeamsOfUsers(@Param("ids") Collection<Long> userIds);

    /** 是否在任一產品的團隊，或對應這些產品且進行中專案的團隊，擔任可編輯的角色。 */
    @Select("""
            <script>
            SELECT EXISTS (
                SELECT 1 FROM team_member m JOIN team_role r ON r.id = m.team_role_id AND r.can_edit AND r.active
                LEFT JOIN project j ON j.id = m.project_id AND j.run_state = 'ACTIVE'
                LEFT JOIN project_product pp ON pp.project_id = j.id
                WHERE m.user_id = #{userId} AND m.left_on IS NULL
                  AND COALESCE(m.product_id, pp.product_id) IN
                      <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>)
            </script>
            """)
    boolean canEditAnyProduct(@Param("userId") long userId, @Param("ids") Collection<Long> productIds);
}
