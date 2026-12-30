package com.freeplm.part;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import tools.jackson.databind.JsonNode;

@Mapper
interface DuplicateMapper {

    enum MatchKind {
        EXACT, SIMILAR
    }

    /** sharedMpn 為雙方共有的製造商與其料號，沒有時為 null。 */
    record Match(long id, String partNumber, String name, String specification, String categoryName, MatchKind kind,
            String sharedMpn) {

        /** 供訊息使用，例如「與 R-0001 完全相同」。 */
        String describe() {
            return "與 " + partNumber + (sharedMpn != null ? " 有相同的製造商料號 " + sharedMpn
                    : kind == MatchKind.EXACT ? " 完全相同" : " 相似");
        }
    }

    /** otherId 為同一組的另一個零件，理由可能記錄在任一方。放行者只有 EXACT 才有。 */
    record Waiver(long otherId, MatchKind kind, String reason, String createdByName, Instant createdAt) {
    }

    /** 已放行但尚未使用。 */
    record PendingWaiver(long id, long approvedBy, String approvedByName, String grantedToName, String reason,
            Instant createdAt) {
    }

    record PersonRow(String displayName, boolean active) {
    }

    /** 匯入檔的一列。 */
    record ImportRow(int row, long categoryId, String name, String specification) {
    }

    /** other 為相同或相似的料號，或檔案中較前面的列。 */
    record ImportMatch(int row, String other, boolean exact) {
    }

    /** 一個零件版次的三字詞組，以 SEPARATOR 連接；沒有內容時為空字串。 */
    record PartTrigrams(String partNumber, String name, String specification) {
    }

    record RowTrigrams(int row, String name, String specification) {
    }

    String SEPARATOR = "\u001f";

    String IMPORT_ROWS = """
            WITH f AS MATERIALIZED (
                SELECT x.row, x."categoryId" AS category_id, normalize_text(x.name) AS name,
                       normalize_text(x.specification) AS specification
                FROM jsonb_to_recordset(#{rows}) AS x(row int, "categoryId" bigint, name text, specification text))
            """;

    /** 比對草稿、審核中、待生效與現行版次，不比對停用的零件與已被取代的版次，與 findMatches 相同。 */
    String COMPARED = """
            WHERE (p.obsolete_from IS NULL OR p.obsolete_from > #{today})
              AND NOT (r.status = 'RELEASED' AND EXISTS (
                  SELECT 1 FROM part_revision n WHERE n.part_id = p.id AND n.status = 'RELEASED'
                  AND n.rev_seq > r.rev_seq AND #{today} >= n.effective_from))
            """;

    /** 與既有零件或檔案中較前面的列完全相同者。 */
    @Select(IMPORT_ROWS + """
            SELECT q.row, '第 ' || q.first || ' 列' AS other, true AS exact
            FROM (SELECT row, min(row) OVER (PARTITION BY category_id, name, specification) AS first FROM f) q
            WHERE q.first != q.row
            UNION ALL
            SELECT DISTINCT f.row, p.part_number, true
            FROM part p JOIN part_revision r ON r.part_id = p.id
            JOIN f ON f.category_id = p.category_id AND f.name = r.name_normalized AND f.specification = r.specification_normalized
            """ + COMPARED + "ORDER BY 1, 2")
    List<ImportMatch> findImportMatches(@Param("rows") JsonNode rows, @Param("today") LocalDate today);

    @Select(IMPORT_ROWS + """
            SELECT row, array_to_string(show_trgm(name), chr(31)) AS name,
                   array_to_string(show_trgm(specification), chr(31)) AS specification
            FROM f ORDER BY row
            """)
    List<RowTrigrams> findRowTrigrams(@Param("rows") JsonNode rows);

    @Select("""
            SELECT p.part_number, array_to_string(show_trgm(r.name_normalized), chr(31)) AS name,
                   array_to_string(show_trgm(r.specification_normalized), chr(31)) AS specification
            FROM part p JOIN part_revision r ON r.part_id = p.id
            """ + COMPARED + "ORDER BY p.part_number")
    List<PartTrigrams> findPartTrigrams(@Param("today") LocalDate today);

    /**
     * 未停用零件中相同或相似者。比對草稿、審核中、待生效與現行版次，不比對已被取代的版次。
     * 規格空白時只比對名稱。製造商與製造商料號相同也視為完全相同。
     */
    @Select("""
            SELECT m.id, m.part_number, m.name, m.specification, m.category_name,
                   CASE WHEN m.exact THEN 'EXACT' ELSE 'SIMILAR' END AS kind, m.shared_mpn
            FROM (
                SELECT DISTINCT ON (p.id) p.id, p.part_number, r.name, r.specification, c.name AS category_name, s.exact, s.score,
                       o.shared_mpn
                FROM (SELECT normalize_text(#{name}) AS name, normalize_text(#{specification}) AS specification) t
                CROSS JOIN part p
                JOIN part_category c ON c.id = p.category_id
                JOIN part_revision r ON r.part_id = p.id
                LEFT JOIN LATERAL (SELECT y.name || ' ' || b.mpn AS shared_mpn
                    FROM manufacturer_part a JOIN manufacturer_part b ON b.manufacturer_id = a.manufacturer_id
                    AND b.mpn_normalized = a.mpn_normalized JOIN company y ON y.id = a.manufacturer_id
                    WHERE a.part_id = #{partId,jdbcType=BIGINT} AND b.part_id = p.id ORDER BY b.id LIMIT 1) o ON true
                CROSS JOIN LATERAL (SELECT
                    o.shared_mpn IS NOT NULL OR p.category_id = #{categoryId} AND r.name_normalized = t.name
                        AND r.specification_normalized = t.specification AS exact,
                    greatest(similarity(r.name_normalized, t.name),
                             CASE WHEN t.specification = '' THEN 0
                                  ELSE similarity(r.specification_normalized, t.specification) END) AS score) s
                WHERE p.id IS DISTINCT FROM #{partId,jdbcType=BIGINT}
                  AND (p.obsolete_from IS NULL OR p.obsolete_from > #{today})
                  AND NOT (r.status = 'RELEASED' AND EXISTS (
                      SELECT 1 FROM part_revision n WHERE n.part_id = p.id AND n.status = 'RELEASED'
                      AND n.rev_seq > r.rev_seq AND n.effective_from <= #{today}))
                  AND (s.exact OR s.score >= #{threshold})
                ORDER BY p.id, s.exact DESC, s.score DESC, r.rev_seq DESC) m
            ORDER BY m.exact DESC, m.score DESC, m.part_number LIMIT #{limit}
            """)
    List<Match> findMatches(@Param("partId") Long partId, @Param("categoryId") long categoryId,
            @Param("name") String name, @Param("specification") String specification,
            @Param("threshold") double threshold, @Param("today") LocalDate today, @Param("limit") int limit);

    @Select("""
            SELECT CASE WHEN w.part_id = #{partId} THEN w.similar_part_id ELSE w.part_id END AS other_id,
                   w.match_kind AS kind, w.reason, u.display_name AS created_by_name, w.created_at
            FROM duplicate_waiver w JOIN app_user u ON u.id = w.created_by
            WHERE w.part_id IS NOT NULL AND (w.part_id = #{partId} OR w.similar_part_id = #{partId})
            ORDER BY w.id
            """)
    List<Waiver> findWaivers(@Param("partId") long partId);

    String PENDING = """
            SELECT w.id, w.approved_by, a.display_name AS approved_by_name, g.display_name AS granted_to_name, w.reason,
                   w.created_at
            FROM duplicate_waiver w JOIN app_user a ON a.id = w.approved_by JOIN app_user g ON g.id = w.granted_to
            WHERE w.part_id IS NULL AND w.similar_part_id = #{partId}
            """;

    @Select(PENDING + "ORDER BY w.id")
    List<PendingWaiver> findPending(@Param("partId") long partId);

    @Select(PENDING + "AND w.granted_to = #{userId}")
    PendingWaiver findPendingFor(@Param("partId") long partId, @Param("userId") long userId);

    @Update("UPDATE duplicate_waiver SET part_id = #{partId} WHERE id = #{id} AND part_id IS NULL")
    int useWaiver(@Param("id") long id, @Param("partId") long partId);

    @Insert("""
            INSERT INTO duplicate_waiver (similar_part_id, match_kind, reason, granted_to, approved_by, created_by)
            VALUES (#{partId}, 'EXACT', #{reason}, #{grantedTo}, #{actorId}, #{actorId})
            """)
    void insertPending(@Param("partId") long partId, @Param("reason") String reason,
            @Param("grantedTo") long grantedTo, @Param("actorId") long actorId);

    @Insert("""
            INSERT INTO duplicate_waiver (part_id, similar_part_id, match_kind, reason, created_by)
            VALUES (#{partId}, #{otherId}, 'SIMILAR', #{reason}, #{actorId})
            ON CONFLICT (part_id, similar_part_id, match_kind)
            DO UPDATE SET reason = excluded.reason, created_by = excluded.created_by, created_at = now()
            """)
    void saveReason(@Param("partId") long partId, @Param("otherId") long otherId, @Param("reason") String reason,
            @Param("actorId") long actorId);

    @Select("SELECT display_name, active FROM app_user WHERE id = #{id}")
    PersonRow findPerson(@Param("id") long id);
}
