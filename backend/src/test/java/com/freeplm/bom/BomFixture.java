package com.freeplm.bom;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.part.PartFixture;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** BOM 測試共用的操作。 */
abstract class BomFixture extends PartFixture {

    protected static final LocalDate JAN = LocalDate.of(2026, 1, 1);

    /** 自製零件；沒有指定產品時為共用。 */
    protected long make(Long... products) {
        Map<String, Object> body = products.length == 0 ? partBody(name()) : dedicatedBody(name(), products);
        body.put("source", "MAKE");
        return createPart(body);
    }

    protected long createBom(long partId) {
        return created(engineer.post("/api/parts/" + partId + "/bom", null)).path("bom").path("id").asLong();
    }

    protected static Map<String, Object> line(int lineNo, long partId, Object quantity) {
        return new HashMap<>(Map.of("lineNo", lineNo, "partId", partId, "quantity", quantity));
    }

    protected static Map<String, Object> with(Map<String, Object> line, String key, Object value) {
        line.put(key, value);
        return line;
    }

    protected static Map<String, Object> substitute(long partId, Object quantity) {
        return Map.of("partId", partId, "quantity", quantity);
    }

    /** 以指定用量 1 的子零件組成明細。 */
    protected static List<Map<String, Object>> lines(long... partIds) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (long id : partIds) {
            lines.add(line((lines.size() + 1) * 10, id, 1));
        }
        return lines;
    }

    protected static Map<String, Object> bomBody(List<Map<String, Object>> lines) {
        return new HashMap<>(Map.of("description", "", "baseQuantity", 1, "lines", lines));
    }

    protected JsonNode bom(ApiClient by, long bomId) {
        return by.get("/api/boms/" + bomId).body();
    }

    protected Response act(ApiClient by, long bomId, String action, Object body) {
        long revision = bom(admin, bomId).path("revisions").path(0).path("id").asLong();
        return by.post("/api/versions/BOM/" + revision + "/" + action, body);
    }

    protected Response saveBom(ApiClient by, long bomId, Map<String, Object> body) {
        Map<String, Object> withVersion = new HashMap<>(body);
        withVersion.putIfAbsent("version", bom(by, bomId).path("checkout").path("version").asInt(0));
        return by.put("/api/boms/" + bomId + "/working-copy", withVersion);
    }

    /** 出庫、修改並入庫。失敗時取消出庫並回傳錯誤。 */
    protected Response edit(long bomId, Map<String, Object> body) {
        assertThat(act(engineer, bomId, "checkout", null).status()).isEqualTo(204);
        Response saved = saveBom(engineer, bomId, body);
        Response result = saved.status() == 200 ? act(engineer, bomId, "checkin", Map.of()) : saved;
        if (result.status() != 200) {
            assertThat(act(engineer, bomId, "cancel", null).status()).isEqualTo(204);
        }
        return result;
    }

    protected void ok(Response r) {
        assertThat(r.status()).as("%s", r.body()).isBetween(200, 299);
    }

    /** 建立零件的 BOM 並入庫，回傳 BOM 編號。 */
    protected long bomOf(long partId, List<Map<String, Object>> lines) {
        long id = createBom(partId);
        ok(edit(id, bomBody(lines)));
        return id;
    }

    // 發行由變更單據執行，尚未實作；以下直接改變資料庫的狀態

    protected void releaseBom(long bomId, LocalDate from) {
        assertThat(jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id = ? "
                + "AND status <> 'RELEASED'").params(from, bomId).update()).isEqualTo(1);
    }

    /** 以空白內容建立下一版草稿。 */
    protected void reviseBom(long bomId, String rev, int seq) {
        jdbc.sql("INSERT INTO bom_revision (bom_id, rev, rev_seq) VALUES (?, ?, ?)").params(bomId, rev, seq).update();
    }

    protected JsonNode errors(Response r) {
        return r.body().path("errors");
    }
}
