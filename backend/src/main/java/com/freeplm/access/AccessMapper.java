package com.freeplm.access;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface AccessMapper {

    record UserRow(long id, String username, String displayName, boolean active, Instant lockedUntil,
            boolean mustChangePassword, int version) {
    }

    record RoleRow(long id, String code, String name, boolean isBuiltin, boolean active, int userCount, int version) {
    }

    record UserRoleRow(long userId, long roleId, String roleName) {
    }

    record RolePermissionRow(long roleId, String permissionCode) {
    }

    String USER = "SELECT id, username, display_name, active, locked_until, must_change_password, version FROM app_user u ";
    String USER_FILTER = """
            <where>
              <if test="keyword != null">
                AND (strpos(lower(username), lower(#{keyword})) > 0 OR strpos(lower(display_name), lower(#{keyword})) > 0)
              </if>
              <if test="active != null">AND active = #{active}</if>
            </where>
            """;
    String ROLE = """
            SELECT id, code, name, is_builtin, active, version,
                   (SELECT count(*) FROM user_role ur WHERE ur.role_id = r.id)::int AS user_count
            FROM role r
            """;

    /** 人員與角色的異動依序執行，避免兩位管理者同時移除對方。 */
    @Select("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('freeplm.access'))) l")
    Integer lockAccess();

    @Select("""
            SELECT count(DISTINCT u.id)
            FROM app_user u JOIN user_role ur ON ur.user_id = u.id JOIN role r ON r.id = ur.role_id AND r.active
            JOIN role_permission p ON p.role_id = r.id AND p.permission_code = 'access.manage'
            WHERE u.active
            """)
    long countManagers();

    @Select("SELECT count(*) FROM app_user")
    long countAllUsers();

    @Select("<script>SELECT count(*) FROM app_user" + USER_FILTER + "</script>")
    long countUsers(@Param("keyword") String keyword, @Param("active") Boolean active);

    @Select("<script>" + USER + USER_FILTER + " ORDER BY active DESC, username LIMIT #{limit} OFFSET #{offset}</script>")
    List<UserRow> findUsers(@Param("keyword") String keyword, @Param("active") Boolean active, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select(USER + "WHERE id = #{id}")
    UserRow findUser(long id);

    @Select("SELECT EXISTS (SELECT 1 FROM app_user WHERE username = #{username})")
    boolean usernameExists(String username);

    @Select(affectData = true, value = """
            INSERT INTO app_user (username, display_name, password_hash, created_by, updated_by)
            VALUES (#{username}, #{displayName}, #{hash}, #{actorId,jdbcType=BIGINT}, #{actorId,jdbcType=BIGINT})
            RETURNING id
            """)
    long insertUser(@Param("username") String username, @Param("displayName") String displayName,
            @Param("hash") String hash, @Param("actorId") Long actorId);

    @Update("""
            UPDATE app_user SET display_name = #{displayName}, updated_at = now(), updated_by = #{actorId},
                   version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateUser(@Param("id") long id, @Param("displayName") String displayName, @Param("version") int version,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE app_user SET active = #{active}, token_version = token_version + 1, failed_count = 0,
                   locked_until = NULL, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int setUserActive(@Param("id") long id, @Param("active") boolean active, @Param("version") int version,
            @Param("actorId") long actorId);

    @Select("""
            <script>
            SELECT ur.user_id, r.id AS role_id, r.name AS role_name
            FROM user_role ur JOIN role r ON r.id = ur.role_id
            WHERE ur.user_id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            ORDER BY r.id
            </script>
            """)
    List<UserRoleRow> findUserRoles(@Param("ids") Collection<Long> userIds);

    @Delete("DELETE FROM user_role WHERE user_id = #{userId}")
    void deleteUserRoles(long userId);

    @Insert("INSERT INTO user_role (user_id, role_id) VALUES (#{userId}, #{roleId})")
    void insertUserRole(@Param("userId") long userId, @Param("roleId") long roleId);

    @Select(ROLE + "ORDER BY is_builtin DESC, id")
    List<RoleRow> findRoles();

    @Select(ROLE + "WHERE id = #{id}")
    RoleRow findRole(long id);

    @Select("SELECT id FROM role WHERE code = #{code}")
    Long findRoleId(String code);

    @Select("SELECT role_id, permission_code FROM role_permission ORDER BY permission_code")
    List<RolePermissionRow> findRolePermissions();

    @Select("SELECT EXISTS (SELECT 1 FROM role WHERE name = #{name} AND id <> #{exceptId})")
    boolean roleNameExists(@Param("name") String name, @Param("exceptId") long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO role (code, name, created_by, updated_by) VALUES (#{code}, #{name}, #{actorId}, #{actorId})
            RETURNING id
            """)
    long insertRole(@Param("code") String code, @Param("name") String name, @Param("actorId") long actorId);

    @Update("""
            UPDATE role SET name = #{name}, active = #{active}, updated_at = now(), updated_by = #{actorId},
                   version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateRole(@Param("id") long id, @Param("name") String name, @Param("active") boolean active,
            @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM role_permission WHERE role_id = #{roleId}")
    void deleteRolePermissions(long roleId);

    @Insert("INSERT INTO role_permission (role_id, permission_code) VALUES (#{roleId}, #{code})")
    void insertRolePermission(@Param("roleId") long roleId, @Param("code") String code);
}
