package com.freeplm.bom;

import com.freeplm.bom.BomData.Line;
import com.freeplm.bom.BomData.Substitute;
import java.math.BigDecimal;
import java.time.Instant;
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
import tools.jackson.databind.JsonNode;

@Mapper
interface BomMapper {

    /** 狀態與零件版次相同。 */
    enum BomState {
        DRAFT, IN_REVIEW, PENDING, CURRENT, SUPERSEDED
    }

    record HeadRow(long bomId, long partId, String partNumber, String rev, int iterationNo, String status) {
    }

    /** 清單的一列，版次為最新版次；currentRev 為今天的現行版次。 */
    record BomRow(long id, long partId, String partNumber, String name, long revisionId, String rev, int iterationNo,
            BomState state, String currentRev, boolean obsolete, Long checkedOutBy, String checkedOutByName) {
    }

    record BomFilter(String keyword, String state, Boolean checkedOut) {
    }

    record BomInfo(long id, long partId, String partNumber, String name, LocalDate obsoleteFrom, boolean obsolete,
            Long obsoleteFormId, String obsoleteFormNumber) {
    }

    record RevisionRow(long id, String rev, int iterationNo, BomState state, LocalDate effectiveFrom, String changeNote,
            Instant updatedAt, String updatedByName, Long releasedFormId, String releasedFormNumber) {
    }

    /** 零件在 BOM 中顯示與檢查所需的資料，名稱取自最新版次。obsoleteFrom 有值代表已停用或已排定停用。 */
    record Component(long id, String partNumber, String name, String specification, String uomCode, int decimalPlaces,
            LocalDate obsoleteFrom, boolean released) {
    }

    record PartNumber(long id, String partNumber) {
    }

    record ParentPart(long id, String partNumber, String source, LocalDate obsoleteFrom, Long bomId) {
    }

    record ContentRow(String description, int baseQuantity, JsonNode attributes) {
    }

    record LineRow(long id, int lineNo, long partId, BigDecimal quantity, String referenceDesignator,
            JsonNode attributes, String remark) {
    }

    record SubstituteRow(long lineId, long partId, BigDecimal quantity) {
    }

    record Cycle(long componentId, String path) {
    }

    /** 需要別名 r 的版次與參數 today。 */
    String STATE = """
            CASE WHEN r.status != 'RELEASED' THEN r.status
                 WHEN r.effective_from > #{today} THEN 'PENDING'
                 WHEN EXISTS (SELECT 1 FROM bom_revision n WHERE n.bom_id = r.bom_id AND n.status = 'RELEASED'
                              AND n.rev_seq > r.rev_seq AND #{today} >= n.effective_from) THEN 'SUPERSEDED'
                 ELSE 'CURRENT' END
            """;
    String LIST = """
            FROM (SELECT b.id, p.id AS part_id, p.part_number, v.name, r.id AS revision_id, r.rev, r.iteration_no,
            """ + STATE + """
             AS state,
                         (SELECT x.rev FROM bom_revision_at(#{today}, false) x WHERE x.bom_id = b.id) AS current_rev,
                         COALESCE(#{today} >= b.obsolete_from, false) AS obsolete,
                         o.checked_out_by, u.display_name AS checked_out_by_name
                  FROM bom b JOIN part p ON p.id = b.part_id
                  JOIN part_revision_at(#{today}, true) v ON v.part_id = p.id
                  JOIN LATERAL (SELECT * FROM bom_revision WHERE bom_id = b.id ORDER BY rev_seq DESC LIMIT 1) r ON true
                  LEFT JOIN checkout o ON o.bom_revision_id = r.id LEFT JOIN app_user u ON u.id = o.checked_out_by) q
            <where>
              <if test="f.keyword != null">
                AND (strpos(normalize_text(q.part_number), normalize_text(#{f.keyword})) > 0
                     OR strpos(normalize_text(q.name), normalize_text(#{f.keyword})) > 0)
              </if>
              <if test="f.state == 'OBSOLETE'">AND q.obsolete</if>
              <if test="f.state != null and f.state != 'OBSOLETE'">
                AND NOT q.obsolete AND (q.state = #{f.state}<if test="f.state == 'CURRENT'"> OR q.current_rev IS NOT NULL</if>)
              </if>
              <if test="f.checkedOut != null">
                AND q.checked_out_by IS <if test="f.checkedOut">NOT</if> NULL
              </if>
            </where>
            """;

    // ---- 查詢 ----

    @Select("<script>SELECT count(*) " + LIST + "</script>")
    long count(@Param("f") BomFilter filter, @Param("today") LocalDate today);

    @Select("<script>SELECT * " + LIST + " ORDER BY q.part_number LIMIT #{limit} OFFSET #{offset}</script>")
    List<BomRow> find(@Param("f") BomFilter filter, @Param("today") LocalDate today, @Param("limit") int limit,
            @Param("offset") int offset);

    @Select("""
            SELECT b.id, b.part_id, p.part_number, v.name, b.obsolete_from,
                   COALESCE(#{today} >= b.obsolete_from, false) AS obsolete, b.obsolete_form_id,
                   f.form_number AS obsolete_form_number
            FROM bom b JOIN part p ON p.id = b.part_id JOIN part_revision_at(#{today}, true) v ON v.part_id = p.id
            LEFT JOIN form f ON f.id = b.obsolete_form_id
            WHERE b.id = #{id}
            """)
    BomInfo findBom(@Param("id") long id, @Param("today") LocalDate today);

    @Select("""
            SELECT r.id, r.rev, r.iteration_no, r.effective_from, r.change_note, r.updated_at,
                   u.display_name AS updated_by_name, r.released_form_id, f.form_number AS released_form_number,
            """ + STATE + """
             AS state
            FROM bom_revision r LEFT JOIN app_user u ON u.id = r.updated_by LEFT JOIN form f ON f.id = r.released_form_id
            WHERE r.bom_id = #{bomId} ORDER BY r.rev_seq DESC
            """)
    List<RevisionRow> findRevisions(@Param("bomId") long bomId, @Param("today") LocalDate today);

    @Select("""
            SELECT b.id AS bom_id, p.id AS part_id, p.part_number, r.rev, r.iteration_no, r.status
            FROM bom_revision r JOIN bom b ON b.id = r.bom_id JOIN part p ON p.id = b.part_id WHERE r.id = #{revisionId}
            """)
    HeadRow findHead(@Param("revisionId") long revisionId);

    @Select("SELECT id FROM bom WHERE id = (SELECT bom_id FROM bom_revision WHERE id = #{revisionId}) FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockBomOfRevision(@Param("revisionId") long revisionId);

    @Select("SELECT description, base_quantity, attributes FROM bom_revision WHERE id = #{revisionId}")
    ContentRow findContent(@Param("revisionId") long revisionId);

    @Select("""
            SELECT id, line_no, child_part_id AS part_id, quantity, reference_designator, attributes, remark
            FROM bom_line WHERE bom_revision_id = #{revisionId} ORDER BY line_no
            """)
    List<LineRow> findLines(@Param("revisionId") long revisionId);

    @Select("""
            SELECT s.bom_line_id AS line_id, s.substitute_part_id AS part_id, s.quantity
            FROM bom_substitute s JOIN bom_line l ON l.id = s.bom_line_id
            WHERE l.bom_revision_id = #{revisionId} ORDER BY s.bom_line_id, s.priority
            """)
    List<SubstituteRow> findSubstitutes(@Param("revisionId") long revisionId);

    @Select("""
            <script>
            SELECT p.id, p.part_number, r.name, r.specification, u.code AS uom_code, u.decimal_places, p.obsolete_from,
                   EXISTS (SELECT 1 FROM part_revision x WHERE x.part_id = p.id AND x.status = 'RELEASED') AS released
            FROM part p JOIN uom u ON u.id = p.uom_id
            JOIN LATERAL (SELECT * FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) r ON true
            WHERE p.id IN <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
            </script>
            """)
    List<Component> findComponents(@Param("ids") Collection<Long> ids);

    @Select("""
            <script>
            SELECT id, part_number FROM part WHERE part_number IN
            <foreach collection="numbers" item="n" open="(" separator="," close=")">#{n}</foreach>
            </script>
            """)
    List<PartNumber> findPartNumbers(@Param("numbers") Collection<String> numbers);

    /**
     * 使用 componentIds 是否會讓 partId 包含自己。先以去除重複的走訪判斷，避免共用零件過多時路徑數量過大；
     * 確定會形成循環時才找出最短的路徑。
     */
    @Select("""
            <script>
            WITH RECURSIVE reach AS (
                SELECT id AS part_id FROM part WHERE id IN
                <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
                UNION SELECT l.part_id FROM reach JOIN active_bom_link(#{today}) l ON l.parent_part_id = reach.part_id
                WHERE reach.part_id != #{partId})
            SELECT EXISTS (SELECT 1 FROM reach WHERE part_id = #{partId})
            </script>
            """)
    boolean formsCycle(@Param("partId") long partId, @Param("ids") Collection<Long> componentIds,
            @Param("today") LocalDate today);

    @Select("""
            <script>
            WITH RECURSIVE walk AS (
                SELECT id AS part_id, id AS component_id, ARRAY[id] AS path FROM part WHERE id IN
                <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
                UNION ALL
                SELECT l.part_id, w.component_id, w.path || l.part_id
                FROM walk w JOIN active_bom_link(#{today}) l ON l.parent_part_id = w.part_id
                WHERE w.part_id != #{partId} AND NOT l.part_id = ANY(w.path)),
            found AS (SELECT component_id, path FROM walk WHERE part_id = #{partId} LIMIT 1)
            SELECT component_id, (SELECT string_agg(p.part_number, ' → ' ORDER BY x.n)
                FROM unnest(#{partId}::bigint || path) WITH ORDINALITY x (id, n) JOIN part p ON p.id = x.id) AS path
            FROM found
            </script>
            """)
    Cycle findCycle(@Param("partId") long partId, @Param("ids") Collection<Long> componentIds,
            @Param("today") LocalDate today);

    // ---- 異動 ----

    /** 同一零件同時建立 BOM 時依序執行。 */
    @Select("SELECT id FROM part WHERE id = #{partId} FOR UPDATE")
    @Options(flushCache = FlushCachePolicy.TRUE)
    Long lockPart(@Param("partId") long partId);

    @Select("""
            SELECT p.id, p.part_number, r.source, p.obsolete_from, b.id AS bom_id
            FROM part p LEFT JOIN bom b ON b.part_id = p.id
            JOIN LATERAL (SELECT source FROM part_revision WHERE part_id = p.id ORDER BY rev_seq DESC LIMIT 1) r ON true
            WHERE p.id = #{partId}
            """)
    ParentPart findParent(@Param("partId") long partId);

    @Select(affectData = true, value = "INSERT INTO bom (part_id, created_by) VALUES (#{partId}, #{actorId}) RETURNING id")
    long insertBom(@Param("partId") long partId, @Param("actorId") long actorId);

    @Select(affectData = true, value = """
            INSERT INTO bom_revision (bom_id, rev, rev_seq, created_by, updated_by)
            VALUES (#{bomId}, 'A', 1, #{actorId}, #{actorId}) RETURNING id
            """)
    long insertFirstRevision(@Param("bomId") long bomId, @Param("actorId") long actorId);

    /** 複製版次的說明與屬性，建立草稿；明細另外新增。 */
    @Select(affectData = true, value = """
            INSERT INTO bom_revision (bom_id, rev, rev_seq, description, base_quantity, attributes, created_by, updated_by)
            SELECT bom_id, #{rev}, #{seq}, description, base_quantity, attributes, #{actorId}, #{actorId}
            FROM bom_revision WHERE id = #{from} RETURNING id
            """)
    long insertNextRevision(@Param("from") long fromRevisionId, @Param("rev") String rev, @Param("seq") int seq,
            @Param("actorId") long actorId);

    @Update("""
            UPDATE bom_revision SET description = #{d.description}, base_quantity = #{d.baseQuantity},
                   attributes = #{d.attributes}, iteration_no = iteration_no + 1, updated_at = now(), updated_by = #{actorId}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updateRevision(@Param("id") long id, @Param("d") BomData data, @Param("actorId") long actorId);

    @Delete("DELETE FROM bom_line WHERE bom_revision_id = #{revisionId}")
    void deleteLines(@Param("revisionId") long revisionId);

    @Select(affectData = true, value = """
            INSERT INTO bom_line (bom_revision_id, line_no, child_part_id, quantity, reference_designator, attributes, remark)
            VALUES (#{revisionId}, #{l.lineNo}, #{l.partId}, #{l.quantity}, #{l.referenceDesignator}, #{l.attributes},
                    #{l.remark}) RETURNING id
            """)
    long insertLine(@Param("revisionId") long revisionId, @Param("l") Line line);

    @Insert("""
            INSERT INTO bom_substitute (bom_line_id, substitute_part_id, priority, quantity)
            VALUES (#{lineId}, #{s.partId}, #{priority}, #{s.quantity})
            """)
    void insertSubstitute(@Param("lineId") long lineId, @Param("priority") int priority, @Param("s") Substitute substitute);

    // ---- 自訂屬性的使用情形，包含小版本與尚未入庫的修改 ----

    String STORED = """
            (SELECT attributes FROM bom_revision
             UNION ALL SELECT snapshot -> 'attributes' FROM revision_iteration WHERE bom_revision_id IS NOT NULL
             UNION ALL SELECT working_copy -> 'attributes' FROM checkout WHERE bom_revision_id IS NOT NULL) s
            """;
    String STORED_LINES = """
            (SELECT attributes FROM bom_line
             UNION ALL SELECT l -> 'attributes' FROM revision_iteration, jsonb_array_elements(snapshot -> 'lines') l
                       WHERE bom_revision_id IS NOT NULL
             UNION ALL SELECT l -> 'attributes' FROM checkout, jsonb_array_elements(working_copy -> 'lines') l
                       WHERE bom_revision_id IS NOT NULL) s
            """;
    String VALUES = "SELECT DISTINCT attributes ->> #{key} FROM ";
    String HAS_VALUE = " WHERE attributes ->> #{key} IS NOT NULL";
    String KEYS = "SELECT DISTINCT k::bigint FROM ";

    @Select(VALUES + STORED + HAS_VALUE)
    List<String> findAttributeValues(@Param("key") String key);

    @Select(KEYS + STORED + ", jsonb_object_keys(attributes) k")
    List<Long> findUsedAttributes();

    @Select(VALUES + STORED_LINES + HAS_VALUE)
    List<String> findLineAttributeValues(@Param("key") String key);

    @Select(KEYS + STORED_LINES + ", jsonb_object_keys(attributes) k")
    List<Long> findUsedLineAttributes();
}
