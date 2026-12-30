package com.freeplm.search;

import com.freeplm.search.SearchField.Choice;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface AdvancedMapper {

    /** state 只有零件、BOM 與文件才有。values 為顯示欄位的文字，沒有內容時為 null。 */
    record Row(long id, Long revisionId, String version, String code, String name, String state, boolean latest, JsonNode values) {
    }

    record AttributeRow(String key, String label, String dataType, JsonNode options) {
    }

    record SavedRow(long id, long ownerId, String ownerName, String name, SearchKind type, JsonNode conditions, JsonNode columns,
            boolean shared, int version) {
    }

    /** source、where、values 與 order 由程式產生，使用者的輸入只在 params。 */
    record Statement(String source, String where, String values, String order, Map<String, Object> params, LocalDate today,
            boolean includeOld) {
    }

    @Select("SELECT q.id, q.revision_id, q.version, q.code, q.name, q.state, q.latest, ${q.values} AS values "
            + "FROM (${q.source}) q WHERE ${q.where} ORDER BY ${q.order} LIMIT #{limit} OFFSET #{offset}")
    List<Row> find(@Param("q") Statement statement, @Param("limit") int limit, @Param("offset") int offset);

    @Select("SELECT count(*) FROM (${q.source}) q WHERE ${q.where}")
    long count(@Param("q") Statement statement);

    // ---- 欄位設定 ----

    @Select("""
            SELECT id::text AS key, label, data_type, options FROM custom_attribute
            WHERE target = #{target} AND is_active ORDER BY sort_order, id
            """)
    List<AttributeRow> findAttributes(@Param("target") String target);

    @Select("""
            SELECT f.field_key AS key, f.label, f.data_type, f.options
            FROM form_field f JOIN form_type_version v ON v.id = f.type_version_id
            WHERE v.form_type_id = #{typeId} AND v.status = 'ACTIVE' AND f.is_searchable AND f.data_type != 'CORE'
            ORDER BY f.sort_order, f.field_key
            """)
    List<AttributeRow> findFormAttributes(@Param("typeId") long typeId);

    /** 已發布的單據類型，包含停用後仍可查詢的類型。 */
    @Select("""
            SELECT t.id::text AS value, t.code || ' ' || v.name AS label FROM form_type t
            JOIN form_type_version v ON v.form_type_id = t.id AND v.status = 'ACTIVE' ORDER BY t.is_builtin DESC, t.id
            """)
    List<Choice> findFormTypes();

    @Select("""
            SELECT s.state_code AS value, s.label FROM form_state s JOIN form_type_version v ON v.id = s.type_version_id
            WHERE v.form_type_id = #{typeId} AND v.status = 'ACTIVE' ORDER BY s.sort_order, s.state_code
            """)
    List<Choice> findFormStates(@Param("typeId") long typeId);

    @Select("""
            SELECT h.code AS value, h.label FROM lifecycle_phase h JOIN lifecycle_template t ON t.id = h.template_id
            WHERE t.subject = #{subject} AND t.status = 'ACTIVE' ORDER BY h.sort_order
            """)
    List<Choice> findPhases(@Param("subject") String subject);

    /** 條件中引用的資料名稱，已刪除時為 null。label 由程式產生。 */
    @Select("SELECT ${label}")
    String findLabel(@Param("label") String label, @Param("id") long id);

    // ---- 儲存的搜尋 ----

    String SAVED = """
            SELECT s.id, s.owner_id, u.display_name AS owner_name, s.name, s.object_type AS type, s.conditions, s.columns,
                   s.is_shared AS shared, s.version
            FROM saved_search s JOIN app_user u ON u.id = s.owner_id
            """;

    /** 自己的搜尋在前，其次為其他人分享的搜尋。 */
    @Select(SAVED + "WHERE s.owner_id = #{userId} OR s.is_shared ORDER BY s.owner_id != #{userId}, s.name, s.id")
    List<SavedRow> findSaved(@Param("userId") long userId);

    @Select(SAVED + "WHERE s.id = #{id}")
    SavedRow findSavedById(@Param("id") long id);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM saved_search WHERE owner_id = #{userId} AND name = #{name}
                           AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})
            """)
    boolean nameTaken(@Param("userId") long userId, @Param("name") String name, @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO saved_search (owner_id, name, object_type, conditions, columns, is_shared)
            VALUES (#{userId}, #{name}, #{type}, #{conditions}, #{columns}, #{shared}) RETURNING id
            """)
    long insert(@Param("userId") long userId, @Param("name") String name, @Param("type") SearchKind type,
            @Param("conditions") JsonNode conditions, @Param("columns") JsonNode columns, @Param("shared") boolean shared);

    @Update("""
            UPDATE saved_search SET name = #{name}, object_type = #{type}, conditions = #{conditions}, columns = #{columns},
                   is_shared = #{shared}, version = version + 1, updated_at = now()
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("name") String name, @Param("type") SearchKind type,
            @Param("conditions") JsonNode conditions, @Param("columns") JsonNode columns, @Param("shared") boolean shared,
            @Param("version") int version);

    @Delete("DELETE FROM saved_search WHERE id = #{id}")
    void delete(@Param("id") long id);
}
