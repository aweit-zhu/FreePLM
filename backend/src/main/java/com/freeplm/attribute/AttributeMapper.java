package com.freeplm.attribute;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface AttributeMapper {

    record Attribute(long id, AttributeTarget target, String label, AttributeType dataType, JsonNode options,
            boolean required, boolean active, int sortOrder, int version) {

        List<String> optionList() {
            return options.valueStream().map(JsonNode::asString).toList();
        }
    }

    record CategoryRow(long attributeId, long id, String code, String name) {
    }

    String COLUMNS = """
            SELECT a.id, a.target, a.label, a.data_type, a.options, a.is_required AS required, a.is_active AS active,
                   a.sort_order, a.version
            FROM custom_attribute a
            """;

    @Select(COLUMNS + "WHERE a.target = #{target} ORDER BY a.sort_order, a.id")
    List<Attribute> findByTarget(@Param("target") AttributeTarget target);

    @Select(COLUMNS + "WHERE a.id = #{id}")
    Attribute find(@Param("id") long id);

    /** 啟用中且適用於指定分類的屬性；限定上層分類時包含其下層。沒有分類的對象不受限制。 */
    @Select("""
            WITH RECURSIVE up AS (
                SELECT id, parent_id FROM part_category WHERE id = #{categoryId,jdbcType=BIGINT}
                UNION SELECT c.id, c.parent_id FROM part_category c JOIN up ON c.id = up.parent_id)
            """ + COLUMNS + """
            WHERE a.target = #{target} AND a.is_active
              AND (NOT EXISTS (SELECT 1 FROM custom_attribute_category c WHERE c.attribute_id = a.id)
                   OR EXISTS (SELECT 1 FROM custom_attribute_category c JOIN up ON up.id = c.category_id
                              WHERE c.attribute_id = a.id))
            ORDER BY a.sort_order, a.id
            """)
    List<Attribute> findApplicable(@Param("target") AttributeTarget target, @Param("categoryId") Long categoryId);

    @Select("""
            SELECT ac.attribute_id, c.id, c.code, c.name FROM custom_attribute_category ac
            JOIN custom_attribute a ON a.id = ac.attribute_id JOIN part_category c ON c.id = ac.category_id
            WHERE a.target = #{target} ORDER BY c.code
            """)
    List<CategoryRow> findCategories(@Param("target") AttributeTarget target);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM custom_attribute
                           WHERE target = #{target} AND normalize_text(label) = normalize_text(#{label})
                             AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})
            """)
    boolean labelTaken(@Param("target") AttributeTarget target, @Param("label") String label,
            @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO custom_attribute (target, label, data_type, options, is_required, sort_order, created_by, updated_by)
            SELECT #{target}, #{label}, #{type}, #{options}, #{required}, COALESCE(max(sort_order), 0) + 1, #{actorId}, #{actorId}
            FROM custom_attribute WHERE target = #{target}
            RETURNING id
            """)
    long insert(@Param("target") AttributeTarget target, @Param("label") String label,
            @Param("type") AttributeType type, @Param("options") JsonNode options, @Param("required") boolean required,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE custom_attribute SET label = #{label}, data_type = #{type}, options = #{options},
                   is_required = #{required}, is_active = #{active}, updated_at = now(), updated_by = #{actorId},
                   version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("label") String label, @Param("type") AttributeType type,
            @Param("options") JsonNode options, @Param("required") boolean required, @Param("active") boolean active,
            @Param("version") int version, @Param("actorId") long actorId);

    @Update("UPDATE custom_attribute SET sort_order = #{order} WHERE id = #{id}")
    void updateOrder(@Param("id") long id, @Param("order") int order);

    @Delete("DELETE FROM custom_attribute WHERE id = #{id} AND version = #{version}")
    int delete(@Param("id") long id, @Param("version") int version);

    @Delete("DELETE FROM custom_attribute_category WHERE attribute_id = #{id}")
    void deleteCategories(@Param("id") long id);

    /** 不存在的分類不會新增。 */
    @Insert("""
            <script>
            INSERT INTO custom_attribute_category (attribute_id, category_id)
            SELECT #{id}, c.id FROM part_category c
            WHERE c.id IN <foreach collection="categoryIds" item="i" open="(" separator="," close=")">#{i}</foreach>
            </script>
            """)
    int insertCategories(@Param("id") long id, @Param("categoryIds") Collection<Long> categoryIds);
}
