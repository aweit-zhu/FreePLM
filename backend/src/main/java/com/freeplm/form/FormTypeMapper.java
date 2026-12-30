package com.freeplm.form;

import com.freeplm.form.FormConfig.ActionEvent;
import com.freeplm.form.FormConfig.NumberReset;
import com.freeplm.form.FormConfig.RequiredAt;
import com.freeplm.form.FormConfig.State;
import com.freeplm.form.FormConfig.Transition;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface FormTypeMapper {

    /** activeVersionId 為空代表尚未發布。draft 為尚未發布的修改。 */
    record TypeRow(long id, String code, boolean builtin, boolean active, String createPermission, JsonNode draft,
            Long activeVersionId, int version) {
    }

    record VersionRow(long id, long typeId, int versionNo, String name, String numberPattern, NumberReset numberReset,
            Instant publishedAt) {
    }

    record FieldRow(String key, String label, FieldType dataType, RequiredAt requiredAt, JsonNode options,
            boolean searchable, boolean locked) {
    }

    record ActionRow(ActionEvent event, String handler, Long endpointId, JsonNode settings, boolean locked) {
    }

    String TYPE = """
            SELECT t.id, t.code, t.is_builtin AS builtin, t.active, t.create_permission, t.draft, t.version,
                   (SELECT v.id FROM form_type_version v WHERE v.form_type_id = t.id AND v.status = 'ACTIVE') AS active_version_id
            FROM form_type t
            """;

    @Select(TYPE + "ORDER BY t.is_builtin DESC, t.id")
    List<TypeRow> findTypes();

    @Select(TYPE + "WHERE t.id = #{id}")
    TypeRow findType(@Param("id") long id);

    /** 發布與儲存草稿依序執行。 */
    @Select("SELECT id FROM form_type WHERE id = #{id} FOR UPDATE")
    Long lockType(@Param("id") long id);

    /** 已有單據的類型；停用後仍可查詢既有單據。 */
    @Select("SELECT DISTINCT v.form_type_id FROM form f JOIN form_type_version v ON v.id = f.type_version_id")
    Set<Long> findUsedTypeIds();

    @Select("SELECT EXISTS (SELECT 1 FROM form_type WHERE code = #{code})")
    boolean codeExists(@Param("code") String code);

    @Select(affectData = true, value = """
            INSERT INTO form_type (code, create_permission, draft, created_by, updated_by)
            VALUES (#{code}, #{permission}, #{draft}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertType(@Param("code") String code, @Param("permission") String permission, @Param("draft") JsonNode draft,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE form_type SET draft = #{draft,jdbcType=OTHER}, active = #{active}, version = version + 1,
                   updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND version = #{version}
            """)
    int updateType(@Param("id") long id, @Param("draft") JsonNode draft, @Param("active") boolean active,
            @Param("version") int version, @Param("actorId") long actorId);

    @Select("""
            SELECT id, form_type_id AS type_id, version_no, name, number_pattern, number_reset, published_at
            FROM form_type_version WHERE id = #{id}
            """)
    VersionRow findVersion(@Param("id") long id);

    @Select("""
            SELECT field_key AS key, label, data_type, required_at, options, is_searchable AS searchable, is_locked AS locked
            FROM form_field WHERE type_version_id = #{id} ORDER BY sort_order, field_key
            """)
    List<FieldRow> findFields(@Param("id") long versionId);

    @Select("""
            SELECT state_code AS code, label, category, is_locked AS locked
            FROM form_state WHERE type_version_id = #{id} ORDER BY sort_order, state_code
            """)
    List<State> findStates(@Param("id") long versionId);

    @Select("""
            SELECT from_state AS "from", to_state AS "to", trigger_event AS event, allowed_team_role_id AS team_role_id,
                   is_locked AS locked
            FROM form_transition WHERE type_version_id = #{id} ORDER BY id
            """)
    List<Transition> findTransitions(@Param("id") long versionId);

    @Select("""
            SELECT event, handler_code AS handler, endpoint_id, config AS settings, is_locked AS locked
            FROM form_action WHERE type_version_id = #{id} ORDER BY sort_order, id
            """)
    List<ActionRow> findActions(@Param("id") long versionId);

    /** 該類型所有版本用過的屬性代碼，新屬性不可重複使用。 */
    @Select("""
            SELECT DISTINCT f.field_key FROM form_field f JOIN form_type_version v ON v.id = f.type_version_id
            WHERE v.form_type_id = #{typeId}
            """)
    List<String> findFieldKeys(@Param("typeId") long typeId);

    @Select("""
            SELECT v.name FROM form_type_version v
            WHERE v.status = 'ACTIVE' AND v.form_type_id <> #{typeId} AND v.number_pattern = #{pattern} LIMIT 1
            """)
    String findNameByPattern(@Param("typeId") long typeId, @Param("pattern") String pattern);

    @Update("UPDATE form_type_version SET status = 'RETIRED' WHERE form_type_id = #{typeId} AND status = 'ACTIVE'")
    void retire(@Param("typeId") long typeId);

    @Select(affectData = true, value = """
            INSERT INTO form_type_version (form_type_id, version_no, name, status, number_pattern, number_reset, published_by)
            SELECT #{typeId}, COALESCE(max(version_no), 0) + 1, #{c.name}, 'ACTIVE', #{c.numberPattern}, #{c.numberReset}, #{actorId}
            FROM form_type_version WHERE form_type_id = #{typeId}
            RETURNING id
            """)
    long insertVersion(@Param("typeId") long typeId, @Param("c") FormConfig config, @Param("actorId") long actorId);

    @Insert("""
            INSERT INTO form_field (type_version_id, field_key, label, data_type, required_at, options, is_searchable,
                                    is_locked, sort_order)
            VALUES (#{versionId}, #{f.key}, #{f.label}, #{f.dataType}, #{f.requiredAt}, #{options}, #{f.searchable},
                    #{f.locked}, #{order})
            """)
    void insertField(@Param("versionId") long versionId, @Param("f") FormConfig.Field field,
            @Param("options") JsonNode options, @Param("order") int order);

    @Insert("""
            INSERT INTO form_state (type_version_id, state_code, label, category, is_locked, sort_order)
            VALUES (#{versionId}, #{s.code}, #{s.label}, #{s.category}, #{s.locked}, #{order})
            """)
    void insertState(@Param("versionId") long versionId, @Param("s") State state, @Param("order") int order);

    @Insert("""
            INSERT INTO form_transition (type_version_id, from_state, to_state, trigger_event, allowed_team_role_id, is_locked)
            VALUES (#{versionId}, #{t.from}, #{t.to}, #{t.event}, #{t.teamRoleId,jdbcType=BIGINT}, #{t.locked})
            """)
    void insertTransition(@Param("versionId") long versionId, @Param("t") Transition transition);

    @Insert("""
            INSERT INTO form_action (type_version_id, event, kind, handler_code, endpoint_id, config, is_locked, sort_order)
            VALUES (#{versionId}, #{a.event}, #{kind}, #{a.handler,jdbcType=VARCHAR}, #{a.endpointId,jdbcType=BIGINT},
                    #{settings}, #{a.locked}, #{order})
            """)
    void insertAction(@Param("versionId") long versionId, @Param("a") FormConfig.Action action, @Param("kind") String kind,
            @Param("settings") JsonNode settings, @Param("order") int order);
}
