package com.freeplm.product;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface ProductMapper {

    /** managers 為目前的產品經理姓名，以頓號分隔。 */
    record Product(long id, String code, String name, String description, long phaseId, String phaseLabel,
            boolean requiresEc, String managers, int version) {
    }

    record Project(long id, String code, String name, LocalDate startDate, LocalDate endDate, RunState runState,
            long phaseId, String phaseLabel, String managers, int version) {
    }

    record Ref(long id, String code, String name) {
    }

    record ProjectProductRow(long projectId, long id, String code, String name) {
    }

    String PRODUCT = """
            SELECT p.id, p.code, p.name, p.description, p.phase_id, l.label AS phase_label, l.requires_ec, p.version,
                   (SELECT string_agg(u.display_name, '、' ORDER BY m.id) FROM team_member m
                    JOIN team_role r ON r.id = m.team_role_id AND r.code = 'PRODUCT_MANAGER'
                    JOIN app_user u ON u.id = m.user_id
                    WHERE m.product_id = p.id AND m.left_on IS NULL) AS managers
            FROM product p JOIN lifecycle_phase l ON l.id = p.phase_id
            """;
    String PROJECT = """
            SELECT p.id, p.code, p.name, p.start_date, p.end_date, p.run_state, p.phase_id, l.label AS phase_label,
                   p.version,
                   (SELECT string_agg(u.display_name, '、' ORDER BY m.id) FROM team_member m
                    JOIN team_role r ON r.id = m.team_role_id AND r.code = 'PROJECT_MANAGER'
                    JOIN app_user u ON u.id = m.user_id
                    WHERE m.project_id = p.id AND m.left_on IS NULL) AS managers
            FROM project p JOIN lifecycle_phase l ON l.id = p.phase_id
            """;
    /** 不同版本的階段設定編號不同，因此以階段代碼篩選。 */
    String FILTER = """
            <where>
              <if test="keyword != null">
                AND (strpos(lower(p.code), lower(#{keyword})) > 0 OR strpos(lower(p.name), lower(#{keyword})) > 0)
              </if>
              <if test="phase != null">AND l.code = #{phase}</if>
            </where>
            """;

    // ---- 產品 ----

    @Select("<script>SELECT count(*) FROM product p JOIN lifecycle_phase l ON l.id = p.phase_id " + FILTER + "</script>")
    long countProducts(@Param("keyword") String keyword, @Param("phase") String phase);

    @Select("<script>" + PRODUCT + FILTER + " ORDER BY p.code LIMIT #{limit} OFFSET #{offset}</script>")
    List<Product> findProducts(@Param("keyword") String keyword, @Param("phase") String phase,
            @Param("limit") int limit, @Param("offset") int offset);

    @Select(PRODUCT + "WHERE p.id = #{id}")
    Product findProduct(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM product WHERE code = #{code})")
    boolean productCodeExists(@Param("code") String code);

    @Select(affectData = true, value = """
            INSERT INTO product (code, name, description, phase_id, created_by, updated_by)
            VALUES (#{code}, #{name}, #{description}, #{phaseId}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertProduct(@Param("code") String code, @Param("name") String name, @Param("description") String description,
            @Param("phaseId") long phaseId, @Param("actorId") long actorId);

    @Update("""
            UPDATE product SET name = #{name}, description = #{description}, updated_at = now(), updated_by = #{actorId},
                   version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateProduct(@Param("id") long id, @Param("name") String name, @Param("description") String description,
            @Param("version") int version, @Param("actorId") long actorId);

    @Delete("DELETE FROM product WHERE id = #{id} AND version = #{version}")
    int deleteProduct(@Param("id") long id, @Param("version") int version);

    @Select("""
            SELECT j.id, j.code, j.name FROM project_product pp JOIN project j ON j.id = pp.project_id
            WHERE pp.product_id = #{productId} ORDER BY j.code
            """)
    List<Ref> findProjectsOfProduct(@Param("productId") long productId);

    // ---- 專案 ----

    @Select("<script>SELECT count(*) FROM project p JOIN lifecycle_phase l ON l.id = p.phase_id " + FILTER + "</script>")
    long countProjects(@Param("keyword") String keyword, @Param("phase") String phase);

    @Select("<script>" + PROJECT + FILTER + " ORDER BY p.code LIMIT #{limit} OFFSET #{offset}</script>")
    List<Project> findProjects(@Param("keyword") String keyword, @Param("phase") String phase,
            @Param("limit") int limit, @Param("offset") int offset);

    @Select(PROJECT + "WHERE p.id = #{id}")
    Project findProject(@Param("id") long id);

    @Select("SELECT EXISTS (SELECT 1 FROM project WHERE code = #{code})")
    boolean projectCodeExists(@Param("code") String code);

    @Select(affectData = true, value = """
            INSERT INTO project (code, name, start_date, end_date, phase_id, created_by, updated_by)
            VALUES (#{code}, #{name}, #{start}, #{end}, #{phaseId}, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertProject(@Param("code") String code, @Param("name") String name, @Param("start") LocalDate start,
            @Param("end") LocalDate end, @Param("phaseId") long phaseId, @Param("actorId") long actorId);

    @Update("""
            UPDATE project SET name = #{name}, start_date = #{start}, end_date = #{end}, updated_at = now(),
                   updated_by = #{actorId}, version = version + 1
            WHERE id = #{id} AND version = #{version}
            """)
    int updateProject(@Param("id") long id, @Param("name") String name, @Param("start") LocalDate start,
            @Param("end") LocalDate end, @Param("version") int version, @Param("actorId") long actorId);

    /** 與建立單據時的檢查互斥，避免取消的同時開立新單據。 */
    @Options(flushCache = FlushCachePolicy.TRUE)
    @Select("SELECT id FROM project WHERE id = #{id} FOR UPDATE")
    Long lockProject(@Param("id") long id);

    @Update("""
            UPDATE project SET run_state = #{state}, updated_at = now(), updated_by = #{actorId}, version = version + 1
            WHERE id = #{id}
            """)
    void updateRunState(@Param("id") long id, @Param("state") RunState state, @Param("actorId") long actorId);

    /** 專案負責且尚未結束的單據。 */
    @Select("""
            SELECT f.form_number || ' ' || f.title || '（' || s.label || '）' FROM form f
            JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
            WHERE f.project_id = #{projectId} AND s.category NOT IN ('COMPLETED', 'TERMINATED') ORDER BY f.id
            """)
    List<String> findOpenForms(@Param("projectId") long projectId);

    @Select("""
            <script>
            SELECT pp.project_id, p.id, p.code, p.name FROM project_product pp JOIN product p ON p.id = pp.product_id
            WHERE pp.project_id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            ORDER BY p.code
            </script>
            """)
    List<ProjectProductRow> findProductsOfProjects(@Param("ids") Collection<Long> projectIds);

    @Delete("DELETE FROM project_product WHERE project_id = #{projectId}")
    void deleteProjectProducts(@Param("projectId") long projectId);

    /** 產品不存在時不會新增。 */
    @Insert("INSERT INTO project_product (project_id, product_id) SELECT #{projectId}, id FROM product WHERE id = #{productId}")
    int insertProjectProduct(@Param("projectId") long projectId, @Param("productId") long productId);
}
