package com.freeplm.access;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface AuthMapper {

    record Account(long id, String username, String displayName, String passwordHash, boolean active, int failedCount,
            Instant lockedUntil, boolean mustChangePassword, int tokenVersion) {
    }

    String COLUMNS = "id, username, display_name, password_hash, active, failed_count, locked_until, "
            + "must_change_password, token_version";

    @Select("SELECT " + COLUMNS + " FROM app_user WHERE username = #{username} FOR UPDATE")
    Account lockByUsername(String username);

    @Select("SELECT " + COLUMNS + " FROM app_user WHERE id = #{id} FOR UPDATE")
    Account lockById(long id);

    /** 帳號啟用中、權杖版本相同且未登出時才回傳。 */
    @Select("""
            SELECT id, username, display_name, password_hash, active, failed_count, locked_until, must_change_password,
                   token_version
            FROM app_user u
            WHERE id = #{userId} AND active AND token_version = #{tokenVersion}
              AND NOT EXISTS (SELECT 1 FROM revoked_token t WHERE t.token_id = #{tokenId,jdbcType=OTHER})
            """)
    Account findValid(TokenService.Token token);

    @Select("""
            SELECT DISTINCT p.permission_code
            FROM user_role ur JOIN role r ON r.id = ur.role_id AND r.active
            JOIN role_permission p ON p.role_id = r.id
            WHERE ur.user_id = #{userId}
            """)
    Set<String> permissions(long userId);

    @Update("UPDATE app_user SET failed_count = #{count}, locked_until = #{until,jdbcType=TIMESTAMP} WHERE id = #{id}")
    void updateFailures(@Param("id") long id, @Param("count") int count, @Param("until") Instant until);

    /** 變更密碼並使既有權杖失效，回傳新的權杖版本。不增加 version，以免與管理員編輯姓名、角色衝突。 */
    @Select(affectData = true, value = """
            UPDATE app_user SET password_hash = #{hash}, must_change_password = #{mustChange},
                   token_version = token_version + 1, failed_count = 0, locked_until = NULL,
                   updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} RETURNING token_version
            """)
    int updatePassword(@Param("id") long id, @Param("hash") String hash, @Param("mustChange") boolean mustChange,
            @Param("actorId") long actorId);

    @Insert("""
            INSERT INTO revoked_token (token_id, user_id, expires_at)
            VALUES (#{tokenId,jdbcType=OTHER}, #{userId}, #{expiresAt}) ON CONFLICT DO NOTHING
            """)
    void revoke(@Param("tokenId") UUID tokenId, @Param("userId") long userId, @Param("expiresAt") Instant expiresAt);

    @Delete("DELETE FROM revoked_token WHERE expires_at < #{now}")
    int deleteExpiredRevocations(Instant now);
}
