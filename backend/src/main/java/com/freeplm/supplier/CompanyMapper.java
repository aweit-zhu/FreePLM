package com.freeplm.supplier;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface CompanyMapper {

    enum Role {
        MANUFACTURER, SUPPLIER
    }

    record Company(long id, String code, String name, boolean manufacturer, boolean supplier, String contact, boolean active,
            int version) {
    }

    /** 這家廠商製造或供應的零件；status 為製造商料號的狀態。 */
    record CompanyPart(long partId, String partNumber, String partName, String manufacturerName, String mpn, MpnStatus status,
            boolean supplied) {
    }

    record CompanyFilter(String keyword, Role role, Boolean active) {
    }

    String COMPANY = """
            SELECT c.id, c.code, c.name, c.is_manufacturer AS manufacturer, c.is_supplier AS supplier, c.contact, c.active, c.version
            FROM company c
            """;
    String FILTER = """
            <where>
              <if test="f.keyword != null">AND (strpos(normalize_text(c.code), normalize_text(#{f.keyword})) > 0
                OR strpos(normalize_text(c.name), normalize_text(#{f.keyword})) > 0)</if>
              <if test="f.role != null and f.role.name() == 'MANUFACTURER'">AND c.is_manufacturer</if>
              <if test="f.role != null and f.role.name() == 'SUPPLIER'">AND c.is_supplier</if>
              <if test="f.active != null">AND c.active = #{f.active}</if>
            </where>
            """;

    @Select("<script>" + COMPANY + FILTER + " ORDER BY c.code LIMIT #{limit} OFFSET #{offset}</script>")
    List<Company> find(@Param("f") CompanyFilter filter, @Param("limit") int limit, @Param("offset") int offset);

    @Select("<script>SELECT count(*) FROM company c " + FILTER + "</script>")
    long count(@Param("f") CompanyFilter filter);

    @Select(COMPANY + "WHERE c.id = #{id}")
    Company findById(@Param("id") long id);

    /** 選用廠商時持有，避免同時被停用。 */
    @Select(affectData = true, value = COMPANY + "WHERE c.id = #{id} FOR SHARE")
    Company hold(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM company WHERE code = #{code})")
    boolean codeTaken(@Param("code") String code);

    @Select("SELECT EXISTS (SELECT 1 FROM manufacturer_part WHERE manufacturer_id = #{id})")
    boolean usedAsManufacturer(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM supplier_quote WHERE supplier_id = #{id})")
    boolean usedAsSupplier(@Param("id") long id);

    @Select(affectData = true, value = """
            INSERT INTO company (code, name, is_manufacturer, is_supplier, contact, created_by, updated_by)
            VALUES (#{code}, #{name}, #{manufacturer}, #{supplier}, #{contact}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insert(@Param("code") String code, @Param("name") String name, @Param("manufacturer") boolean manufacturer,
            @Param("supplier") boolean supplier, @Param("contact") String contact, @Param("actorId") long actorId);

    @Update("""
            UPDATE company SET name = #{name}, is_manufacturer = #{manufacturer}, is_supplier = #{supplier}, contact = #{contact},
                   active = #{active}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int update(@Param("id") long id, @Param("name") String name, @Param("manufacturer") boolean manufacturer,
            @Param("supplier") boolean supplier, @Param("contact") String contact, @Param("active") boolean active,
            @Param("version") int version, @Param("actorId") long actorId);

    @Select("SELECT DISTINCT part_id FROM manufacturer_part WHERE manufacturer_id = #{id} ORDER BY part_id")
    List<Long> findPartIds(@Param("id") long id);

    String PARTS = """
            FROM manufacturer_part m JOIN part p ON p.id = m.part_id JOIN company c ON c.id = m.manufacturer_id
            CROSS JOIN LATERAL (SELECT EXISTS (SELECT 1 FROM supplier_quote q
                                WHERE q.manufacturer_part_id = m.id AND q.supplier_id = #{id}) AS supplied) s
            WHERE m.manufacturer_id = #{id} OR s.supplied
            """;

    @Select("""
            SELECT p.id AS part_id, p.part_number,
                   (SELECT r.name FROM part_revision r WHERE r.part_id = p.id ORDER BY r.rev_seq DESC LIMIT 1) AS part_name,
                   c.name AS manufacturer_name, m.mpn, m.status, s.supplied
            """ + PARTS + "ORDER BY p.part_number, m.priority, m.id LIMIT #{limit} OFFSET #{offset}")
    List<CompanyPart> findParts(@Param("id") long id, @Param("limit") int limit, @Param("offset") int offset);

    @Select("SELECT count(*) " + PARTS)
    long countParts(@Param("id") long id);
}
