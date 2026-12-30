package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.approval.ApprovalFixture;
import com.freeplm.common.BusinessDate;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** 發行類單據測試共用的操作。申請人為 engineer，團隊有 rd1、rd2（研發主管）與 qa，產品經理為 lead。 */
public abstract class ChangeFixture extends ApprovalFixture {

    protected static final LocalDate JAN = LocalDate.of(2026, 1, 1);

    /** Document Change 的第二關為文管代表，由 qa 兼任。 */
    @BeforeEach
    void setUpChange() {
        member(productId, qa, "DOC_CONTROL_REP");
    }

    protected LocalDate today() {
        return BusinessDate.today();
    }

    // ---- 資料 ----

    /** 自製零件；沒有指定產品時為共用。 */
    protected long make(Long... products) {
        Map<String, Object> body = products.length == 0 ? partBody(name()) : dedicatedBody(name(), products);
        body.put("source", "MAKE");
        return createPart(body);
    }

    /** 直接設為已發行的零件，用於不需要經過單據的前置資料。 */
    protected long released(long partId) {
        release(partId, JAN);
        return partId;
    }

    protected static List<Map<String, Object>> lines(long... partIds) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (long id : partIds) {
            lines.add(new HashMap<>(Map.of("lineNo", (lines.size() + 1) * 10, "partId", id, "quantity", 1)));
        }
        return lines;
    }

    protected long bom(long partId, List<Map<String, Object>> lines) {
        long id = created(engineer.post("/api/parts/" + partId + "/bom", null)).path("bom").path("id").asLong();
        editBom(engineer, id, lines);
        return id;
    }

    protected void editBom(ApiClient by, long bomId, List<Map<String, Object>> lines) {
        ok(act(by, "BOM", bomId, "checkout", null));
        ok(saveBom(by, bomId, lines));
        ok(act(by, "BOM", bomId, "checkin", Map.of()));
    }

    protected Response saveBom(ApiClient by, long bomId, List<Map<String, Object>> lines) {
        return by.put("/api/boms/" + bomId + "/working-copy", Map.of("description", "", "baseQuantity", 1, "lines", lines,
                "version", by.get("/api/boms/" + bomId).body().path("checkout").path("version").asInt(0)));
    }

    /** 由指定的人以單據發行 BOM。零件與子零件須已發行。 */
    protected long releasedBom(long partId, long... children) {
        long bom = bom(partId, lines(children));
        long form = form("BA", Map.of());
        add(form, "BOM", bom, "RELEASE");
        releaseForm(form);
        return bom;
    }

    protected static final byte[] PDF = "%PDF-1.7 content".getBytes(StandardCharsets.US_ASCII);

    protected long document(boolean file) {
        long id = created(engineer.post("/api/documents", Map.of("type", "DRAWING", "name", name()))).path("document").path("id").asLong();
        if (file) {
            ok(act(engineer, "DOCUMENT", id, "checkout", null));
            ok(engineer.upload("/api/documents/" + id + "/files?version=" + engineer.get("/api/documents/" + id).body().path("checkout")
                    .path("version").asInt(), "drawing.pdf", PDF));
            ok(act(engineer, "DOCUMENT", id, "checkin", Map.of()));
        }
        return id;
    }

    protected JsonNode data(String kind, long id) {
        return admin.get("/api/" + kind.toLowerCase() + "s/" + id).body();
    }

    protected JsonNode latest(String kind, long id) {
        return data(kind, id).path("revisions").path(0);
    }

    /** 最新版次，格式為「版次 狀態」。 */
    protected String version(String kind, long id) {
        String table = kind.toLowerCase();
        return jdbc.sql("SELECT rev || ' ' || status FROM " + table + "_revision WHERE " + table + "_id = ? ORDER BY rev_seq DESC LIMIT 1")
                .param(id).query(String.class).single();
    }

    protected Response act(ApiClient by, String kind, long id, String action, Object body) {
        return by.post("/api/versions/" + kind + "/" + latest(kind, id).path("id").asLong() + "/" + action, body);
    }

    /** 修改零件的規格並入庫。加上隨機文字，避免與其他測試的零件相似。 */
    protected void editPart(long id, String specification) {
        JsonNode r = latest("PART", id);
        Map<String, Object> body = new HashMap<>(Map.of("categoryId", categoryId, "uomId", uomId, "name", r.path("name").asString(),
                "specification", specification + " " + name(), "source", r.path("source").asString()));
        JsonNode part = detail(id).path("part");
        body.put("scope", part.path("scope").asString());
        body.put("productIds", detail(id).path("products").valueStream().map(p -> p.path("id").asLong()).toList());
        ok(act(engineer, "PART", id, "checkout", null));
        ok(save(engineer, id, body));
        ok(act(engineer, "PART", id, "checkin", Map.of()));
    }

    /** 產品進入必須走 EC 的量產階段。 */
    protected void production(long product) {
        jdbc.sql("UPDATE product SET phase_id = (SELECT id FROM lifecycle_phase WHERE code = 'PRODUCTION') WHERE id = ?")
                .param(product).update();
    }

    protected void finishedGood(long product, long partId) {
        jdbc.sql("INSERT INTO product_item (product_id, part_id) VALUES (?, ?)").params(product, partId).update();
    }

    // ---- 單據 ----

    protected long typeId(String code) {
        return jdbc.sql("SELECT id FROM form_type WHERE code = ?").param(code).query(Long.class).single();
    }

    /** attributes 沒有指定的內建欄位以今天與固定的原因填寫。 */
    protected long form(ApiClient by, String type, Map<String, String> attributes) {
        Map<String, String> all = new HashMap<>(Map.of("description", "變更原因", "planned_effective_date", today().toString()));
        all.putAll(attributes);
        return created(create(by, typeId(type), all)).path("form").path("id").asLong();
    }

    protected long form(String type, Map<String, String> attributes) {
        return form(engineer, type, attributes);
    }

    /** 計畫於 days 天後生效的單據。 */
    protected long formIn(String type, int days) {
        return form(type, Map.of("planned_effective_date", today().plusDays(days).toString()));
    }

    protected Response tryAdd(ApiClient by, long form, String kind, long id, String action) {
        return by.post("/api/changes/" + form + "/items", Map.of("kind", kind, "id", id, "action", action));
    }

    /** 加入項目並回傳項目編號。零件改版與停用時庫存處置為不影響。 */
    protected long add(long form, String kind, long id, String action) {
        long item = created(tryAdd(engineer, form, kind, id, action)).path("items").valueStream()
                .filter(i -> i.path("subjectId").asLong() == id).findFirst().orElseThrow().path("id").asLong();
        if (kind.equals("PART") && !action.equals("RELEASE")) {
            ok(stock(engineer, form, item, "NO_IMPACT"));
        }
        return item;
    }

    protected Response stock(ApiClient by, long form, long item, String value) {
        return by.put("/api/changes/" + form + "/items/" + item, Map.of("stockDisposition", value));
    }

    protected Response remove(ApiClient by, long form, long item) {
        return by.send(HttpMethod.DELETE, "/api/changes/" + form + "/items/" + item, null);
    }

    protected JsonNode change(long form) {
        return admin.get("/api/changes/" + form).body();
    }

    protected Response trySubmit(long form) {
        return engineer.post("/api/forms/" + form + "/submit", null);
    }

    /** 送簽並通過研發主管與品保兩關。 */
    protected long releaseForm(long form) {
        submit(form);
        approve(form, rd1, qa);
        return form;
    }

    protected Response cancel(ApiClient by, long form) {
        return by.post("/api/forms/" + form + "/cancel", Map.of("reason", "不需要了"));
    }

    protected static List<String> codes(Response r) {
        return r.body().path("errors").valueStream().map(e -> e.path("code").asString()).toList();
    }

    protected static void ok(Response r) {
        assertThat(r.status()).as("%s", r.body()).isBetween(200, 299);
    }

    // ---- 採用確認 ----

    protected JsonNode adoption(ApiClient by, long form) {
        return by.get("/api/forms/" + form + "/adoption").body();
    }

    protected Response adopt(ApiClient by, long form, ApiClient assignee, boolean agree, String comment) {
        Map<String, Object> body = new HashMap<>(Map.of("assigneeId", userId(assignee), "agree", agree));
        body.put("comment", comment);
        return by.post("/api/forms/" + form + "/adoption/decide", body);
    }

    /** 最近一輪的確認，格式為「確認人編號:結果」。 */
    protected List<String> confirms(long form) {
        JsonNode all = adoption(admin, form).path("confirms");
        int round = all.path(0).path("roundNo").asInt();
        return all.valueStream().filter(c -> c.path("roundNo").asInt() == round)
                .map(c -> c.path("assigneeId").asLong() + ":" + c.path("result").asString()).toList();
    }
}
