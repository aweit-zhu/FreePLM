package com.freeplm.search;

import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import tools.jackson.databind.JsonNode;

@Mapper
interface SearchMapper {

    /** revisionId、version 與 state 在沒有版次的資料為 null。latest 為 false 代表舊版次。 */
    record Hit(SearchKind type, long objectId, Long revisionId, String version, String code, String title,
            String content, String state, boolean latest) {
    }

    /** status 為 EVALUATING、APPROVED 或 DISABLED。 */
    record MpnHit(long partId, String manufacturer, String mpn, String status) {
    }

    /** words 為正規化後的關鍵字，whole 為全部相連的內容。limit 為最多計算的筆數，null 代表不限制。 */
    record Criteria(String whole, List<Word> words, SearchKind type, boolean includeOld, Integer limit) {
    }

    /** pattern 為已跳脫萬用字元的內容，供 LIKE 使用。 */
    record Word(String text, String pattern) {
    }

    @Select("SELECT refresh_search_index(#{kind}, #{id})::text")
    @Options(flushCache = FlushCachePolicy.TRUE)
    String refresh(@Param("kind") SearchKind kind, @Param("id") long id);

    @Insert("""
            INSERT INTO search_index (object_type, object_id, revision_id, rev_seq, version_label, code, title, content, state_code,
                                      effective_from, superseded_from, obsolete_from, is_latest, updated_at)
            SELECT * FROM search_source WHERE object_type = #{kind}
              AND object_id IN (SELECT value::bigint FROM jsonb_array_elements_text(#{ids}))
            """)
    void add(@Param("kind") SearchKind kind, @Param("ids") JsonNode ids);

    String MATCHES = """
            FROM search_index s
            <where>
              <foreach collection="c.words" item="w">AND s.search_text LIKE '%' || #{w.pattern} || '%' </foreach>
              <if test="c.type != null">AND s.object_type = #{c.type}</if>
              <if test="!c.includeOld">AND s.is_latest</if>
            </where>
            """;

    /** 依編號完全符合、編號開頭符合、編號或名稱包含、其他內容的順序排列。 */
    @Select("<script>" + """
            SELECT s.object_type AS type, s.object_id, s.revision_id, s.version_label AS version, s.code, s.title,
                   s.content,
                   CASE WHEN s.superseded_from &lt;= #{today} THEN 'SUPERSEDED'
                        WHEN s.obsolete_from &lt;= #{today} THEN 'OBSOLETE'
                        WHEN s.state_code = 'RELEASED' AND s.effective_from > #{today} THEN 'PENDING'
                        WHEN s.state_code = 'RELEASED' THEN 'CURRENT'
                        ELSE s.state_code END AS state,
                   s.is_latest AS latest
            """ + MATCHES + """
            ORDER BY CASE
                WHEN s.code_normalized = #{c.whole}
                  <foreach collection="c.words" item="w">OR s.code_normalized = #{w.text} </foreach> THEN 0
                WHEN starts_with(s.code_normalized, #{c.whole})
                  <foreach collection="c.words" item="w">OR starts_with(s.code_normalized, #{w.text}) </foreach> THEN 1
                WHEN <foreach collection="c.words" item="w" separator=" AND ">
                  (strpos(s.code_normalized, #{w.text}) > 0 OR strpos(s.title_normalized, #{w.text}) > 0)</foreach> THEN 2
                ELSE 3 END,
                s.code, array_position(ARRAY['PRODUCT', 'PROJECT', 'PART', 'BOM', 'DOCUMENT', 'FORM', 'SUPPLIER'], s.object_type::text), s.object_id,
                s.rev_seq DESC
            LIMIT #{size} OFFSET #{offset}
            </script>""")
    List<Hit> find(@Param("c") Criteria criteria, @Param("today") LocalDate today, @Param("size") int size,
            @Param("offset") int offset);

    /** 符合任一關鍵字的製造商料號。 */
    @Select("<script>" + """
            SELECT m.part_id, c.name AS manufacturer, m.mpn, m.status FROM manufacturer_part m JOIN company c ON c.id = m.manufacturer_id
            WHERE m.part_id IN <foreach collection="partIds" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND (<foreach collection="words" item="w" separator=" OR ">strpos(m.mpn_normalized, #{w.text}) > 0</foreach>)
            ORDER BY m.part_id, m.priority, m.id
            </script>""")
    List<MpnHit> findMpns(@Param("partIds") List<Long> partIds, @Param("words") List<Word> words);

    @Select("<script>SELECT count(*) FROM (SELECT 1 " + MATCHES
            + "<if test='c.limit != null'>LIMIT #{c.limit}</if>) m</script>")
    long count(@Param("c") Criteria criteria);
}
