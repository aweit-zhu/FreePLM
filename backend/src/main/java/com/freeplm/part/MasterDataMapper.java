package com.freeplm.part;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface MasterDataMapper {

    /** inUse：已被零件或自訂屬性使用，不能刪除或變更代碼。 */
    record Category(long id, Long parentId, String code, String name, boolean active, boolean inUse, int version) {
    }

    String CATEGORY = """
            SELECT c.id, c.parent_id, c.code, c.name, c.active, c.version,
                   EXISTS (SELECT 1 FROM part p WHERE p.category_id = c.id)
                   OR EXISTS (SELECT 1 FROM custom_attribute_category a WHERE a.category_id = c.id) AS in_use
            FROM part_category c
            """;
    String UOM = """
            SELECT u.id, u.code, u.name, u.decimal_places, u.active, u.version,
                   EXISTS (SELECT 1 FROM part p WHERE p.uom_id = u.id) AS in_use
            FROM uom u
            """;

    // ---- 分類 ----

    @Select(CATEGORY + "ORDER BY c.code")
    List<Category> findCategories();

    @Select(CATEGORY + "WHERE c.id = #{id}")
    Category findCategory(@Param("id") long id);

    /** 等待正在使用這個分類建立零件的交易完成。 */
    @Select("SELECT id FROM part_category WHERE id = #{id} FOR UPDATE")
    Long lockCategory(@Param("id") long id);

    /** 建立零件期間，分類的代碼不可被修改。 */
    @Select("SELECT id FROM part_category WHERE id = #{id} FOR SHARE")
    Long holdCategory(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM part_category WHERE code = #{code} AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})")
    boolean categoryCodeTaken(@Param("code") String code, @Param("exceptId") Long exceptId);

    /** id 是否為 ancestorId 本身或其下層。 */
    @Select("""
            WITH RECURSIVE up AS (
                SELECT id, parent_id FROM part_category WHERE id = #{id}
                UNION SELECT c.id, c.parent_id FROM part_category c JOIN up ON c.id = up.parent_id)
            SELECT EXISTS (SELECT 1 FROM up WHERE id = #{ancestorId})
            """)
    boolean isWithin(@Param("id") long id, @Param("ancestorId") long ancestorId);

    @Select(affectData = true, value = """
            INSERT INTO part_category (parent_id, code, name, created_by, updated_by)
            VALUES (#{parentId,jdbcType=BIGINT}, #{code}, #{name}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertCategory(@Param("parentId") Long parentId, @Param("code") String code, @Param("name") String name,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE part_category SET parent_id = #{parentId,jdbcType=BIGINT}, code = #{code}, name = #{name},
                   active = #{active}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateCategory(@Param("id") long id, @Param("parentId") Long parentId, @Param("code") String code,
            @Param("name") String name, @Param("active") boolean active, @Param("version") int version,
            @Param("actorId") long actorId);

    @Delete("DELETE FROM part_category WHERE id = #{id} AND version = #{version}")
    int deleteCategory(@Param("id") long id, @Param("version") int version);

    // ---- 計量單位 ----

    @Select(UOM + "ORDER BY u.code")
    List<Uom> findUoms();

    @Select(UOM + "WHERE u.id = #{id}")
    Uom findUom(@Param("id") long id);

    @Select("""
            SELECT EXISTS (SELECT 1 FROM uom WHERE lower(code) = lower(#{code})
                           AND id IS DISTINCT FROM #{exceptId,jdbcType=BIGINT})
            """)
    boolean uomCodeTaken(@Param("code") String code, @Param("exceptId") Long exceptId);

    @Select(affectData = true, value = """
            INSERT INTO uom (code, name, decimal_places, created_by, updated_by)
            VALUES (#{code}, #{name}, #{decimalPlaces}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertUom(@Param("code") String code, @Param("name") String name, @Param("decimalPlaces") int decimalPlaces,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE uom SET code = #{code}, name = #{name}, decimal_places = #{decimalPlaces}, active = #{active},
                   updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateUom(@Param("id") long id, @Param("code") String code, @Param("name") String name,
            @Param("decimalPlaces") int decimalPlaces, @Param("active") boolean active, @Param("version") int version,
            @Param("actorId") long actorId);

    @Delete("DELETE FROM uom WHERE id = #{id} AND version = #{version}")
    int deleteUom(@Param("id") long id, @Param("version") int version);
}
