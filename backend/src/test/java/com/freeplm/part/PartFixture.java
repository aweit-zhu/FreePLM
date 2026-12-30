package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.IntegrationTest;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** 零件測試共用的資料。名稱以 unique 產生且彼此不相似，避免觸發一料多號檢查。 */
public abstract class PartFixture extends IntegrationTest {

    protected ApiClient admin;
    protected ApiClient engineer;
    protected ApiClient lead;
    protected long categoryId;
    protected String categoryCode;
    protected long uomId;

    @BeforeEach
    void setUpPart() {
        admin = loginAs("ADMIN");
        engineer = loginAs("RD_ENGINEER");
        lead = loginAs("RD_MANAGER");
        categoryCode = unique("C");
        categoryId = category(null, categoryCode);
        uomId = uom(0);
    }

    protected long category(Long parentId, String code) {
        Map<String, Object> body = new HashMap<>(Map.of("code", code, "name", "分類" + code));
        body.put("parentId", parentId);
        return created(admin.post("/api/settings/part-categories", body)).path("id").asLong();
    }

    protected long uom(int decimalPlaces) {
        return created(admin.post("/api/settings/uoms",
                Map.of("code", unique("U"), "name", "單位", "decimalPlaces", decimalPlaces))).path("id").asLong();
    }

    protected long userId(ApiClient c) {
        return c.get("/api/auth/me").body().path("id").asLong();
    }

    /** 建立產品，並將指定人員加入為研發成員。 */
    protected long product(ApiClient... members) {
        long id = created(lead.post("/api/products",
                Map.of("code", unique("PD-"), "name", "測試產品", "managerId", userId(lead)))).path("product").path("id").asLong();
        long role = jdbc.sql("SELECT id FROM team_role WHERE code = 'RD_MEMBER'").query(Long.class).single();
        for (ApiClient m : members) {
            assertThat(lead.post("/api/teams/PRODUCT/" + id + "/members", Map.of("userId", userId(m), "teamRoleId", role))
                    .status()).isEqualTo(201);
        }
        return id;
    }

    /** 不相似的名稱：以雜湊產生的英數字。 */
    protected static String name() {
        return UUID.randomUUID().toString();
    }

    protected Map<String, Object> partBody(String name) {
        return new HashMap<>(Map.of("categoryId", categoryId, "uomId", uomId, "scope", "COMMON", "name", name,
                "specification", "", "source", "BUY"));
    }

    protected Map<String, Object> dedicatedBody(String name, Long... productIds) {
        Map<String, Object> body = partBody(name);
        body.put("scope", "DEDICATED");
        body.put("productIds", List.of(productIds));
        return body;
    }

    protected static JsonNode created(ApiClient.Response r) {
        assertThat(r.status()).as("%s", r.body()).isEqualTo(201);
        return r.body();
    }

    protected long createPart(String name) {
        return createPart(partBody(name));
    }

    protected long createPart(Map<String, Object> body) {
        return created(engineer.post("/api/parts", body)).path("part").path("id").asLong();
    }

    /** 出庫、修改並入庫。成功時回傳零件，失敗時回傳錯誤並取消出庫。 */
    protected ApiClient.Response update(ApiClient by, long id, Map<String, Object> body) {
        String version = "/api/versions/PART/" + revisionId(id);
        var checkout = by.post(version + "/checkout", null);
        if (checkout.status() != 204) {
            return checkout;
        }
        var saved = save(by, id, body);
        var checkin = saved.status() == 200 ? by.post(version + "/checkin", Map.of()) : saved;
        if (checkin.status() == 200) {
            return by.get("/api/parts/" + id);
        }
        assertThat(by.post(version + "/cancel", null).status()).isEqualTo(204);
        return checkin;
    }

    /** 只儲存工作副本。body 沒有 version 時使用目前的值。 */
    protected ApiClient.Response save(ApiClient by, long id, Map<String, Object> body) {
        Map<String, Object> withVersion = new HashMap<>(body);
        withVersion.putIfAbsent("version", by.get("/api/parts/" + id).body().path("checkout").path("version").asInt(0));
        return by.put("/api/parts/" + id + "/working-copy", withVersion);
    }

    /** 最新版次。 */
    protected long revisionId(long partId) {
        return detail(partId).path("revisions").path(0).path("id").asLong();
    }

    protected ApiClient.Response delete(ApiClient by, String uri) {
        return by.send(HttpMethod.DELETE, uri, null);
    }

    protected ApiClient.Response deletePart(ApiClient by, long id) {
        return delete(by, "/api/parts/" + id + "?version=" + detail(id).path("part").path("version").asInt());
    }

    protected JsonNode detail(long id) {
        return admin.get("/api/parts/" + id).body();
    }

    protected String number(long id) {
        return detail(id).path("part").path("partNumber").asString();
    }

    // 發行由變更單據執行，尚未實作；以下直接改變資料庫的狀態

    protected void release(long partId, LocalDate effectiveFrom) {
        assertThat(jdbc.sql("UPDATE part_revision SET status = 'RELEASED', effective_from = ? "
                + "WHERE part_id = ? AND status <> 'RELEASED'").params(effectiveFrom, partId).update()).isEqualTo(1);
    }

    protected void addRevision(long partId, String rev, int seq, String name) {
        jdbc.sql("INSERT INTO part_revision (part_id, rev, rev_seq, name, source, attributes) "
                + "SELECT part_id, ?, ?, ?, source, attributes FROM part_revision WHERE part_id = ? AND rev_seq = ?")
                .params(rev, seq, name, partId, seq - 1).update();
    }

    protected void obsolete(long partId, LocalDate from) {
        jdbc.sql("UPDATE part SET obsolete_from = ? WHERE id = ?").params(from, partId).update();
    }
}
