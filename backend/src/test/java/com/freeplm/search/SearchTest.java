package com.freeplm.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.common.BusinessDate;
import com.freeplm.part.PartFixture;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.JsonNode;

class SearchTest extends PartFixture {

    private static final LocalDate TODAY = BusinessDate.today();

    // ---- 比對與排序 ----

    @Test
    void ignoresCaseWidthAndHyphens() {
        String tag = tag();
        part(tag + "-0001", "Power Module", "DC-DC 5V");
        for (String q : List.of(tag + "-0001", tag.toLowerCase() + "0001", fullWidth(tag) + "－０００１", tag + " 0001")) {
            assertThat(codes(q)).as(q).containsExactly(tag + "-0001");
        }
        assertThat(codes(tag + " powermodule")).as("名稱中的空白").hasSize(1);
        assertThat(codes(tag + "\u3000ｄｃｄｃ")).as("以全形空白分開").hasSize(1);
    }

    @Test
    void ordersByCodeThenOtherContent() {
        String tag = tag();
        String other = "A" + tag();
        part(other, "適用 " + tag + "-01 的配件", "");
        part("X" + tag + "-01", name(), "");
        part(tag + "-011", name(), "");
        part(tag + "-01", name(), "");
        List<String> found = codes(tag + "01");
        assertThat(found).hasSize(4);
        assertThat(found.subList(0, 2)).containsExactly(tag + "-01", tag + "-011");
        assertThat(found.subList(2, 4)).containsExactlyInAnyOrder(other, "X" + tag + "-01");
    }

    @Test
    void titleComesBeforeOtherContent() {
        String word = "詞彙" + tag();
        part("A" + tag(), name(), "規格提到 " + word);
        String named = "Z" + tag();
        part(named, "名稱有 " + word, "");
        assertThat(codes(word)).hasSize(2).startsWith(named);
    }

    @Test
    void everyKeywordMustMatchWithinAField() {
        String tag = tag();
        part(tag, "電源模組", "12V");
        assertThat(codes(tag + " 電源 12v")).containsExactly(tag);
        assertThat(codes(tag + " 電源 24v")).isEmpty();
        assertThat(codes(tag + "電源")).as("不跨欄位比對").isEmpty();
    }

    @Test
    void wildcardsAreLiteral() {
        String tag = tag();
        part(tag + "A", "誤差 1% 電阻", "");
        part(tag + "B", "誤差 10 電阻", "");
        assertThat(codes(tag + " 1%")).containsExactly(tag + "A");
        assertThat(codes(tag + " _")).isEmpty();
        assertThat(codes(tag + " \\")).isEmpty();
    }

    @Test
    void emptyKeywordFindsNothing() {
        for (String q : List.of("", "  ", "-", "－ -")) {
            assertThat(search(q).path("total").asInt()).isZero();
        }
        assertThat(admin.get("/api/search").status()).isEqualTo(200);
        assertThat(admin.get("/api/search?q=" + "a".repeat(201)).status()).isEqualTo(400);
        assertThat(anonymous().get("/api/search?q=a").status()).isEqualTo(401);
    }

    @Test
    void pagesAndFiltersByType() {
        String tag = tag();
        for (int i = 1; i <= 5; i++) {
            part(tag + "-" + i, name(), "");
        }
        createBom(make(tag + "-6"));
        JsonNode second = search(tag, "&type=PART&size=4&page=2");
        assertThat(second.path("total").asInt()).isEqualTo(6);
        assertThat(each(second, "code")).containsExactly(tag + "-5", tag + "-6");
        assertThat(each(search(tag, "&type=BOM"), "type")).containsExactly("BOM");
        assertThat(each(search(tag + "6"), "type")).containsExactly("PART", "BOM");
    }

    @Test
    void shortKeywordsAreLimited() {
        // 直接寫入索引，避免建立大量零件；其他測試不使用這個字
        jdbc.sql("INSERT INTO search_index (object_type, object_id, rev_seq, code, title, content, is_latest, updated_at) "
                + "SELECT 'PRODUCT', -n, 1, 'LIM-' || n, '龘', '', true, now() FROM generate_series(1, 501) n").update();
        try {
            JsonNode result = search("龘", "&size=100&page=5");
            assertThat(result.path("limited").asBoolean()).isTrue();
            assertThat(result.path("total").asInt()).isEqualTo(500);
            assertThat(result.path("items").size()).isEqualTo(100);
            assertThat(search("龘", "&size=100&page=6").path("items").size()).isZero();
            JsonNode longer = search("龘 LIM-");
            assertThat(longer.path("limited").asBoolean()).isFalse();
            assertThat(longer.path("total").asInt()).isEqualTo(501);
        } finally {
            jdbc.sql("DELETE FROM search_index WHERE object_id < 0").update();
        }
    }

    // ---- 內容範圍與同步 ----

    @Test
    void findsProductsAndProjects() {
        String code = tag();
        long manager = userId(lead);
        JsonNode product = created(lead.post("/api/products",
                Map.of("code", code, "name", "溫控器", "description", "可連網", "managerId", manager))).path("product");
        long id = product.path("id").asLong();
        assertThat(codes(code + " 可連網")).hasSize(1);
        assertThat(lead.put("/api/products/" + id, Map.of("name", "加濕器", "description", "",
                "version", product.path("version").asInt())).status()).isEqualTo(200);
        assertThat(codes(code + " 溫控器")).isEmpty();
        assertThat(codes(code + " 加濕器")).hasSize(1);

        String project = tag();
        created(lead.post("/api/projects", Map.of("code", project, "name", "量產導入", "startDate", "2026-01-01",
                "endDate", "2026-12-31", "productIds", List.of(id), "managerId", manager)));
        assertThat(each(search(project), "type")).containsExactly("PROJECT");

        String unused = tag();
        JsonNode p = created(lead.post("/api/products", Map.of("code", unused, "name", "暫存", "managerId", manager)))
                .path("product");
        assertThat(delete(lead, "/api/products/" + p.path("id").asLong() + "?version=" + p.path("version").asInt())
                .status()).isEqualTo(204);
        assertThat(codes(unused)).isEmpty();
    }

    @Test
    void onlyCheckedInContentIsFound() {
        String tag = tag();
        long id = make(tag);
        createBom(id);
        String version = "/api/versions/PART/" + revisionId(id);
        assertThat(engineer.post(version + "/checkout", null).status()).isEqualTo(204);
        Map<String, Object> body = partBody(name());
        body.put("source", "MAKE");
        body.put("specification", "鈦合金");
        assertThat(save(engineer, id, body).status()).isEqualTo(200);
        assertThat(codes(tag + " 鈦合金")).as("尚未入庫").isEmpty();

        assertThat(engineer.post(version + "/checkin", Map.of()).status()).isEqualTo(200);
        JsonNode found = search(tag + " 鈦合金");
        assertThat(each(found, "type")).as("BOM 使用零件的名稱與規格").containsExactly("PART", "BOM");
        assertThat(states(found)).containsExactly("A.2 DRAFT", "A.1 DRAFT");
    }

    @Test
    void deletedPartAndBomDisappear() {
        String tag = tag();
        long id = make(tag);
        createBom(id);
        assertThat(codes(tag)).hasSize(2);
        assertThat(deletePart(engineer, id).status()).isEqualTo(204);
        assertThat(codes(tag)).isEmpty();
    }

    @Test
    void oldRevisionsAreOptional() {
        String tag = tag();
        long id = part(tag, "舊名稱", "");
        release(id, TODAY.minusDays(9));
        addRevision(id, "B", 2, "新名稱");
        release(id, TODAY.minusDays(1));
        addRevision(id, "C", 3, "下一版");
        release(id, TODAY.plusDays(1));
        refresh(id);
        assertThat(states(search(tag))).containsExactly("C PENDING");
        assertThat(codes(tag + " 舊名稱")).isEmpty();
        assertThat(states(search(tag, "&includeOld=true"))).containsExactly("C PENDING", "B CURRENT", "A SUPERSEDED");
        assertThat(states(search(tag + " 舊名稱", "&includeOld=true"))).containsExactly("A SUPERSEDED");
    }

    @Test
    void obsoletePartsAreMarked() {
        String tag = tag();
        long id = part(tag, name(), "");
        release(id, TODAY.minusDays(9));
        obsolete(id, TODAY.plusDays(1));
        refresh(id);
        assertThat(states(search(tag))).containsExactly("A CURRENT");
        obsolete(id, TODAY);
        refresh(id);
        assertThat(states(search(tag))).containsExactly("A OBSOLETE");
    }

    @Test
    void rebuildRestoresIndex() {
        String tag = tag();
        long id = part(tag, name(), "");
        jdbc.sql("DELETE FROM search_index WHERE object_type = 'PART' AND object_id = ?").param(id).update();
        assertThat(codes(tag)).isEmpty();
        JdbcClient db = JdbcClient.create(new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/freeplm", POSTGRES.getUsername(), POSTGRES.getPassword()));
        long total = db.sql("SELECT rebuild_search_index()").query(Long.class).single();
        assertThat(total).isEqualTo(db.sql("SELECT count(*) FROM search_source").query(Long.class).single());
        assertThat(codes(tag)).containsExactly(tag);
    }

    // ---- 共用 ----

    /** 不會是其他測試料號的一部分。 */
    private static String tag() {
        return unique("ZQ") + "Q";
    }

    private long part(String number, String name, String specification) {
        Map<String, Object> body = new HashMap<>(partBody(name));
        body.put("partNumber", number);
        body.put("specification", specification);
        return createPart(body);
    }

    private long make(String number) {
        Map<String, Object> body = new HashMap<>(partBody(name()));
        body.put("partNumber", number);
        body.put("source", "MAKE");
        return createPart(body);
    }

    private void createBom(long partId) {
        created(engineer.post("/api/parts/" + partId + "/bom", null));
    }

    /** 測試直接修改資料庫後更新索引。 */
    private void refresh(long partId) {
        jdbc.sql("SELECT refresh_search_index('PART', ?)::text").param(partId).query(String.class).single();
    }

    private JsonNode search(String q) {
        return search(q, "");
    }

    private JsonNode search(String q, String more) {
        var r = admin.get("/api/search?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8).replace("+", "%20") + more);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return r.body();
    }

    private List<String> codes(String q) {
        return each(search(q), "code");
    }

    private static List<String> each(JsonNode result, String field) {
        return StreamSupport.stream(result.path("items").spliterator(), false).map(i -> i.path(field).asString()).toList();
    }

    private static List<String> states(JsonNode result) {
        return StreamSupport.stream(result.path("items").spliterator(), false)
                .map(i -> i.path("version").asString() + " " + i.path("state").asString()).toList();
    }

    private static String fullWidth(String ascii) {
        StringBuilder s = new StringBuilder();
        ascii.chars().forEach(c -> s.append((char) (c + 0xFEE0)));
        return s.toString();
    }
}
