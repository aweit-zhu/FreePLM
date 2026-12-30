package com.freeplm.audit;

import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import tools.jackson.databind.JsonNode;

@Mapper
interface AuditMapper {

    String FILTER = """
            <where>
              <if test="f.actorId != null">AND a.actor_id = #{f.actorId}</if>
              <if test="f.actor != null">
                AND (strpos(u.username, lower(#{f.actor})) > 0 OR strpos(lower(u.display_name), lower(#{f.actor})) > 0)
              </if>
              <if test="f.subjectType != null">AND a.subject_type = #{f.subjectType}</if>
              <if test="f.subjectId != null">AND a.subject_id = #{f.subjectId}</if>
              <if test="f.subject != null">AND strpos(lower(a.subject_label), lower(#{f.subject})) > 0</if>
              <if test="f.action != null">AND a.action = #{f.action}</if>
              <if test="f.from != null">AND a.occurred_at >= #{f.from}</if>
              <if test="f.to != null">AND a.occurred_at &lt; #{f.to}</if>
            </where>
            """;

    @Insert("""
            INSERT INTO audit_log (actor_id, action, subject_type, subject_id, subject_label, before_data, after_data, reason)
            VALUES (#{actorId,jdbcType=BIGINT}, #{action}, #{t.type}, #{t.id,jdbcType=BIGINT}, #{t.label},
                    #{before,jdbcType=OTHER}, #{after,jdbcType=OTHER}, #{reason,jdbcType=VARCHAR})
            """)
    void insert(@Param("actorId") Long actorId, @Param("action") AuditAction action,
            @Param("t") AuditService.Target target, @Param("before") JsonNode before, @Param("after") JsonNode after,
            @Param("reason") String reason);

    /** rows 的每一項包含 id、label 與 after。 */
    @Insert("""
            INSERT INTO audit_log (actor_id, action, subject_type, subject_id, subject_label, after_data)
            SELECT #{actorId}, #{action}, #{type}, x.id, x.label, x.after
            FROM jsonb_to_recordset(#{rows}) AS x(id bigint, label text, after jsonb)
            """)
    void insertAll(@Param("actorId") long actorId, @Param("action") AuditAction action, @Param("type") AuditSubject type,
            @Param("rows") JsonNode rows);

    @Select("<script>SELECT count(*) FROM audit_log a LEFT JOIN app_user u ON u.id = a.actor_id " + FILTER + "</script>")
    long count(@Param("f") AuditFilter filter);

    @Select("<script>" + """
            SELECT a.id, a.occurred_at, a.actor_id, u.display_name AS actor_name, a.action, a.subject_type, a.subject_id,
                   a.subject_label, a.before_data, a.after_data, a.reason
            FROM audit_log a LEFT JOIN app_user u ON u.id = a.actor_id
            """ + FILTER + " ORDER BY a.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<AuditEntry> find(@Param("f") AuditFilter filter, @Param("limit") int limit, @Param("offset") int offset);
}
