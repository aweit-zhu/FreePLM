package com.freeplm.integration;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface ProgramMapper {

    record EndpointRow(long id, String name, String url, String secretEncrypted, int timeoutSeconds, int maxAttempts,
            JsonNode outputs, boolean active, int version) {
    }

    String ENDPOINT = """
            SELECT id, name, url, secret_encrypted, timeout_seconds, max_attempts, outputs, active, version FROM webhook_endpoint
            """;

    @Select(ENDPOINT + "ORDER BY name")
    List<EndpointRow> findAll();

    @Select(ENDPOINT + "WHERE id = #{id}")
    EndpointRow find(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM webhook_endpoint WHERE name = #{name} AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})")
    boolean nameExists(@Param("name") String name, @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO webhook_endpoint (name, url, secret_encrypted, timeout_seconds, max_attempts, outputs, active, created_by, updated_by)
            VALUES (#{e.name}, #{e.url}, #{e.secretEncrypted}, #{e.timeoutSeconds}, #{e.maxAttempts}, #{e.outputs}, #{e.active},
                    #{actorId}, #{actorId})
            RETURNING id
            """)
    long insert(@Param("e") EndpointRow endpoint, @Param("actorId") long actorId);

    @Update("""
            UPDATE webhook_endpoint SET name = #{e.name}, url = #{e.url}, secret_encrypted = #{e.secretEncrypted},
                   timeout_seconds = #{e.timeoutSeconds}, max_attempts = #{e.maxAttempts}, outputs = #{e.outputs},
                   active = #{e.active}, version = version + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{e.id} AND version = #{e.version}
            """)
    int update(@Param("e") EndpointRow endpoint, @Param("actorId") long actorId);
}
