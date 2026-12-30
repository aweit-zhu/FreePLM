package com.freeplm.bom;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient.Response;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 10,000 個零件、10 階的單一產品，另有 500 個零件由多個上層共用，並有 1 顆用於 2,000 份 BOM 的螺絲。
 * 展開、反查與循環檢查都須在 2 秒內完成。零件使用獨立的編號範圍，避免影響其他測試。
 */
class StructurePerformanceTest extends BomFixture {

    private static final Logger log = LoggerFactory.getLogger(StructurePerformanceTest.class);
    private static final Duration LIMIT = Duration.ofSeconds(2);
    private static final int PARTS = 10_000;
    /** 每階的最後一個序號，共 10 階：1、3、9、27、81、243、729、2187、3000、其餘。 */
    private static final int[] LEVEL_END = {1, 4, 13, 40, 121, 364, 1093, 3280, 6280, PARTS};

    @Test
    void largeStructureStaysWithinTwoSeconds() {
        long root = createStructure();
        long screw = root + PARTS;
        // 先執行一次，排除首次載入與執行計畫的時間
        expand(root, "");

        Response current = measure("展開（依日期）", () -> expand(root, ""));
        assertThat(current.body().size()).isGreaterThan(PARTS);
        int depth = 0;
        for (var row : current.body()) {
            depth = Math.max(depth, row.path("level").asInt());
        }
        assertThat(depth).isEqualTo(9);
        measure("展開（工作版）", () -> expand(root, "&working=true"));
        long leaf = root + PARTS - 1;
        assertThat(measure("最底層零件多階反查", () -> usages(leaf)).body().path("usages").size()).isGreaterThanOrEqualTo(9);
        assertThat(measure("共用螺絲多階反查", () -> usages(screw)).body().path("usages").size()).isGreaterThan(3_000);

        long bom = createBom(make());
        ok(act(engineer, bom, "checkout", null));
        measure("加入最上層零件時的循環檢查", () -> saveBom(engineer, bom, bomBody(lines(root))));
        measure("BOM 清單", () -> admin.get("/api/boms?size=20"));

        // 搜尋須在 1 秒內回應
        Duration second = Duration.ofSeconds(1);
        admin.get("/api/search?q=perf");
        assertThat(measure("搜尋料號", second, () -> admin.get("/api/search?q=perf09999&type=PART")).body().path("total")
                .asInt()).isEqualTo(1);
        assertThat(measure("搜尋符合全部零件的關鍵字", second, () -> admin.get("/api/search?q=perf&page=100")).body()
                .path("total").asInt()).isGreaterThan(PARTS);
        assertThat(measure("搜尋一個字", second, () -> admin.get("/api/search?q=a&includeOld=true")).body()
                .path("limited").asBoolean()).isTrue();
        measure("搜尋料號、名稱與規格", second, () -> admin.get("/api/search?q=perf%205v%20abc"));
        measure("搜尋沒有結果", second, () -> admin.get("/api/search?q=zzzzzz"));

        // 進階搜尋直接查詢各資料表，條件複雜時也須在 2 秒內回應
        assertThat(advanced("進階搜尋零件", "PART", "ALL", "updatedAt", rule("name", "NOT_CONTAINS", "zzzz"),
                rule("category", "EQ", categoryId), rule("state", "EQ", "CURRENT"))).isGreaterThan(PARTS);
        assertThat(advanced("進階搜尋使用螺絲的 BOM", "BOM", "ALL", "product", rule("component", "EQ", screw),
                rule("state", "EQ", "CURRENT"))).isEqualTo(2_000);
        advanced("進階搜尋任一符合", "PART", "ANY", "product", rule("specification", "CONTAINS", "5V"),
                rule("product", "NOT_EMPTY", null), rule("checkedOutBy", "EQ", "ME"));
    }

    private static Map<String, Object> rule(String field, String operator, Object value) {
        Map<String, Object> rule = new HashMap<>(Map.of("field", field, "operator", operator));
        rule.put("value", value == null ? null : value.toString());
        return rule;
    }

    @SafeVarargs
    private int advanced(String what, String type, String match, String sort, Map<String, Object>... rules) {
        return measure(what, () -> admin.post("/api/search/advanced?size=100", Map.of("type", type, "match", match, "rules", List.of(rules),
                "includeOld", false, "descending", true, "sort", sort, "columns", List.of("product", "checkedOutBy", "state"))))
                .body().path("total").asInt();
    }

    private Response expand(long partId, String query) {
        return admin.get("/api/parts/" + partId + "/structure?date=2026-06-01" + query);
    }

    private Response usages(long partId) {
        return admin.get("/api/parts/" + partId + "/where-used?multi=true");
    }

    private Response measure(String what, Supplier<Response> request) {
        return measure(what, LIMIT, request);
    }

    private Response measure(String what, Duration limit, Supplier<Response> request) {
        long start = System.nanoTime();
        Response r = request.get();
        Duration time = Duration.ofNanos(System.nanoTime() - start);
        log.info("效能：{} {} 毫秒", what, time.toMillis());
        ok(r);
        assertThat(time).as(what).isLessThan(limit);
        return r;
    }

    /** 回傳最上層零件的編號，之後的零件依序為 root + 1、root + 2…，最後一個為共用螺絲。 */
    private long createStructure() {
        // 程式使用的帳號不能修改序號與建立資料表，因此以資料庫管理者建立
        JdbcClient db = JdbcClient.create(new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/freeplm", POSTGRES.getUsername(), POSTGRES.getPassword()));
        long root = db.sql("SELECT COALESCE(max(id), 0) + 1000 FROM part").query(Long.class).single();
        db.sql("INSERT INTO part (id, part_number, category_id, uom_id, scope) OVERRIDING SYSTEM VALUE "
                + "SELECT ? + n, 'PERF-' || lpad(n::text, 5, '0'), ?, ?, 'COMMON' FROM generate_series(0, ?) n")
                .params(root, categoryId, uomId, PARTS).update();
        db.sql("INSERT INTO part_revision (part_id, rev, rev_seq, name, specification, source, status, effective_from) "
                + "SELECT id, 'A', 1, md5(id::text), 'DC 5V 電源模組', 'MAKE', 'RELEASED', DATE '2026-01-01' FROM part WHERE id >= ?")
                .param(root).update();
        db.sql("SELECT setval(pg_get_serial_sequence('part', 'id'), max(id)) FROM part").query(Long.class).single();
        // 每個零件的上層為前一階的零件，依序平均分配；每 20 個再多一個上層
        StringBuilder links = new StringBuilder();
        for (int level = 1; level < LEVEL_END.length; level++) {
            int from = LEVEL_END[level - 1];
            int above = level == 1 ? 0 : LEVEL_END[level - 2];
            links.append(links.isEmpty() ? "" : " UNION ALL ").append(
                    "SELECT %d + (n - %d) %% %d AS parent, n AS child, 1 AS kind FROM generate_series(%d, %d) n"
                            .formatted(above, from, from - above, from, LEVEL_END[level] - 1));
            links.append(" UNION ALL SELECT %d + (n - %d + 1) %% %d, n, 2 FROM generate_series(%d, %d, 20) n WHERE %d > 1"
                    .formatted(above, from, from - above, from, LEVEL_END[level] - 1, from - above));
        }
        links.append(" UNION ALL SELECT n, " + PARTS + ", 3 FROM generate_series(1, 2000) n");
        db.sql("CREATE TABLE perf_link AS SELECT parent, child, row_number() OVER (PARTITION BY parent ORDER BY child) AS n FROM ("
                + links + ") l").update();
        db.sql("INSERT INTO bom (part_id) SELECT DISTINCT ? + parent FROM perf_link").param(root).update();
        db.sql("INSERT INTO bom_revision (bom_id, rev, rev_seq) SELECT id, 'A', 1 FROM bom WHERE part_id >= ?").param(root).update();
        db.sql("INSERT INTO bom_line (bom_revision_id, line_no, child_part_id, quantity) "
                + "SELECT r.id, l.n, ? + l.child, 2 FROM perf_link l JOIN bom b ON b.part_id = ? + l.parent "
                + "JOIN bom_revision r ON r.bom_id = b.id").params(root, root).update();
        db.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = DATE '2026-01-01' "
                + "WHERE bom_id IN (SELECT id FROM bom WHERE part_id >= ?)").param(root).update();
        for (String table : List.of("part", "part_revision", "bom", "bom_revision", "bom_line")) {
            db.sql("ANALYZE " + table).update();
        }
        db.sql("DROP TABLE perf_link").update();
        db.sql("SELECT rebuild_search_index()").query(Long.class).single();
        db.sql("ANALYZE search_index").update();
        return root;
    }
}
