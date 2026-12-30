package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;

class PartTest extends PartFixture {

    // ---- 4.1 資料庫限制 ----

    @Test
    void databaseKeepsRevisionRules() {
        LocalDate day = LocalDate.of(2027, 1, 1);
        long id = createPart(name());
        assertThatThrownBy(() -> addRevision(id, "B", 2, "x")).as("同時只有一個工作版次")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_part_revision_working");
        release(id, day);
        assertThatThrownBy(() -> addRevision(id, "A", 2, "x")).as("版次代號唯一")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_part_revision_rev");
        addRevision(id, "B", 2, "x");
        assertThatThrownBy(() -> release(id, day)).as("生效日唯一")
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_part_revision_effective");
        assertThatThrownBy(() -> jdbc.sql("UPDATE part_revision SET effective_from = ? WHERE part_id = ? AND rev = 'B'")
                .params(day.plusDays(1), id).update()).as("草稿沒有生效日").hasMessageContaining("ck_part_revision_effective");
        assertThatThrownBy(() -> jdbc.sql("UPDATE part_revision SET name = 'y' WHERE part_id = ? AND rev = 'A'").param(id)
                .update()).as("已發行不可修改").isInstanceOf(DataAccessException.class).hasMessageContaining("已發行的版次不能修改");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM part_revision WHERE part_id = ? AND rev = 'A'").param(id).update())
                .hasMessageContaining("已發行的版次不能修改");
    }

    // ---- 4.2 分類與計量單位 ----

    private ApiClient.Response updateCategory(long id, Long parentId, String code, boolean active) {
        JsonNode current = categoryNode(id);
        Map<String, Object> body = new HashMap<>(Map.of("code", code, "name", current.path("name").asString(), "active",
                active, "version", current.path("version").asInt()));
        body.put("parentId", parentId);
        return admin.put("/api/settings/part-categories/" + id, body);
    }

    private JsonNode categoryNode(long id) {
        return find(admin.get("/api/part-categories").body(), id);
    }

    private static JsonNode find(JsonNode list, long id) {
        return list.valueStream().filter(n -> n.path("id").asLong() == id).findFirst().orElseThrow();
    }

    private ApiClient.Response deleteCategory(long id) {
        return delete(admin, "/api/settings/part-categories/" + id + "?version=" + categoryNode(id).path("version").asInt());
    }

    @Test
    void categoryInUseKeepsCodeAndCannotBeDeleted() {
        assertThat(updateCategory(categoryId, null, "Z" + categoryCode, true).status()).as("未使用時可以改代碼").isEqualTo(200);
        createPart(name());
        assertThat(updateCategory(categoryId, null, categoryCode, true).code()).isEqualTo("category_in_use");
        var rejected = deleteCategory(categoryId);
        assertThat(rejected.code()).isEqualTo("in_use");
        assertThat(rejected.body().path("detail").asString()).contains("停用");

        assertThat(updateCategory(categoryId, null, "Z" + categoryCode, false).status()).isEqualTo(200);
        assertThat(engineer.post("/api/parts", partBody(name())).code()).isEqualTo("category_unavailable");
        long unused = category(null, unique("D"));
        assertThat(deleteCategory(unused).status()).isEqualTo(204);
        assertThat(admin.post("/api/settings/part-categories", Map.of("code", ("z" + categoryCode).toLowerCase(), "name", "x"))
                .code()).isEqualTo("duplicate_code");
    }

    @Test
    void categoryTreeHasNoCycle() {
        long child = category(categoryId, unique("D"));
        long grandchild = category(child, unique("E"));
        assertThat(updateCategory(categoryId, grandchild, categoryCode, true).code()).isEqualTo("category_cycle");
        assertThat(updateCategory(categoryId, categoryId, categoryCode, true).code()).isEqualTo("category_cycle");
        assertThat(updateCategory(grandchild, categoryId, unique("E"), true).status()).isEqualTo(200);
        assertThat(deleteCategory(categoryId).code()).as("仍有下層分類").isEqualTo("in_use");
    }

    @Test
    void uomInUseCannotBeDeleted() {
        JsonNode uom = find(admin.get("/api/uoms").body(), uomId);
        assertThat(uom.path("inUse").asBoolean()).isFalse();
        createPart(name());
        assertThat(delete(admin, "/api/settings/uoms/" + uomId + "?version=1").code()).isEqualTo("in_use");
        assertThat(admin.put("/api/settings/uoms/" + uomId, Map.of("code", uom.path("code").asString(), "name", "單位",
                "decimalPlaces", 0, "active", false, "version", 1)).status()).isEqualTo(200);
        assertThat(engineer.post("/api/parts", partBody(name())).code()).isEqualTo("uom_unavailable");
        assertThat(delete(admin, "/api/settings/uoms/" + uom(2) + "?version=1").status()).isEqualTo(204);
        assertThat(admin.post("/api/settings/uoms",
                Map.of("code", uom.path("code").asString().toLowerCase(), "name", "x", "decimalPlaces", 0)).code())
                .isEqualTo("duplicate_code");
        assertThat(admin.post("/api/settings/uoms", Map.of("code", unique("U"), "name", "x", "decimalPlaces", 7)).status())
                .isEqualTo(400);
    }

    @ParameterizedTest
    @CsvSource({"0, 1.5, false", "0, 2, true", "0, 2.000, true", "0, 100, true", "2, 1.25, true", "2, 1.250, true",
            "2, 1.255, false"})
    void quantityFollowsUomPrecision(int decimalPlaces, BigDecimal quantity, boolean accepted) {
        Uom uom = new Uom(1, "PCS", "個", decimalPlaces, true, true, 1);
        if (accepted) {
            uom.requireQuantity("quantity", quantity);
        } else {
            assertThatThrownBy(() -> uom.requireQuantity("quantity", quantity)).isInstanceOf(ApiException.class)
                    .hasMessageContaining(decimalPlaces == 0 ? "只接受整數" : "2 位小數");
        }
    }

    @Test
    void onlyAuthorizedUsersMaintainMasterData() {
        assertThat(engineer.post("/api/settings/part-categories", Map.of("code", "X", "name", "x")).status()).isEqualTo(403);
        assertThat(engineer.post("/api/settings/uoms", Map.of("code", "X", "name", "x", "decimalPlaces", 0)).status())
                .isEqualTo(403);
        assertThat(engineer.get("/api/settings/attributes?target=PART").status()).isEqualTo(403);
        assertThat(engineer.get("/api/part-categories").status()).isEqualTo(200);
    }

    // ---- 4.3 建立、編輯、刪除 ----

    @Test
    void createsDraftWithGeneratedNumber() {
        Map<String, Object> body = partBody(" " + name() + " ");
        body.put("partNumber", " ");
        JsonNode first = created(engineer.post("/api/parts", body));
        assertThat(first.path("part").path("partNumber").asString()).isEqualTo(categoryCode + "-000001");
        JsonNode revision = first.path("revisions").get(0);
        assertThat(first.path("revisions").size()).isEqualTo(1);
        assertThat(revision.path("rev").asString() + "." + revision.path("iterationNo").asInt()).isEqualTo("A.1");
        assertThat(revision.path("state").asString()).isEqualTo("DRAFT");
        assertThat(revision.path("name").asString()).isEqualTo(body.get("name").toString().strip());

        // 流水號已被手動使用時取下一號
        Map<String, Object> manual = partBody(name());
        manual.put("partNumber", (categoryCode + "-000002").toLowerCase());
        createPart(manual);
        assertThat(number(createPart(name()))).isEqualTo(categoryCode + "-000003");

        manual.put("name", name());
        var duplicate = engineer.post("/api/parts", manual);
        assertThat(duplicate.code()).isEqualTo("duplicate_number");
        assertThat(duplicate.body().path("detail").asString()).contains(categoryCode + "-000002");
    }

    @ParameterizedTest
    @CsvSource({"categoryId", "uomId", "scope", "name", "source"})
    void requiredFieldsAreReported(String field) {
        Map<String, Object> body = partBody(name());
        body.remove(field);
        var r = engineer.post("/api/parts", body);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.body().path("errors").findValuesAsString("field")).containsExactly(field);
    }

    @Test
    void onlyEngineersEdit() {
        long id = createPart(name());
        for (String role : List.of("VIEWER", "QA", "ADMIN", "RD_MANAGER")) {
            ApiClient other = loginAs(role);
            assertThat(other.post("/api/parts", partBody(name())).status()).as(role).isEqualTo(403);
            assertThat(update(other, id, partBody(name())).status()).as(role).isEqualTo(403);
            assertThat(deletePart(other, id).status()).as(role).isEqualTo(403);
            assertThat(other.get("/api/parts/" + id).body().path("canEdit").asBoolean()).isFalse();
        }
        assertThat(detail(id).path("part").path("version").asInt()).isEqualTo(1);
    }

    @Test
    void updatesDraftAndRecordsChanges() {
        String before = name();
        long id = createPart(before);
        long other = category(null, unique("D"));
        Map<String, Object> body = partBody(name());
        body.put("specification", "M3");
        body.put("source", "MAKE");
        body.put("categoryId", other);
        body.put("version", 1);
        assertThat(update(engineer, id, body).status()).isEqualTo(200);
        assertThat(update(engineer, id, body).code()).isEqualTo("stale_version");
        assertThat(number(id)).as("料號不隨分類改變").startsWith(categoryCode);

        JsonNode history = engineer.get("/api/audit-logs/subjects/PART/" + id).body().path("items");
        assertThat(history.findValuesAsString("action")).containsExactly("UPDATE", "CREATE");
        assertThat(history.get(0).path("beforeData").path("name").asString()).isEqualTo(before);
        assertThat(history.get(0).path("afterData").path("name").asString()).isEqualTo(body.get("name"));
        assertThat(history.get(0).path("afterData").path("source").asString()).isEqualTo("自製");
        assertThat(history.get(0).path("afterData").has("uom")).as("未變動的欄位不記錄").isFalse();
    }

    @Test
    void releasedAndReviewedRevisionsCannotBeEdited() {
        long id = createPart(name());
        jdbc.sql("UPDATE part_revision SET status = 'IN_REVIEW' WHERE part_id = ?").param(id).update();
        assertThat(update(engineer, id, partBody(name())).code()).isEqualTo("revision_in_review");
        release(id, LocalDate.of(2026, 1, 1));
        var released = update(engineer, id, partBody(name()));
        assertThat(released.code()).isEqualTo("revision_released");
        assertThat(released.body().path("detail").asString()).contains("Item Change", "ECR");
        assertThat(deletePart(engineer, id).code()).isEqualTo("part_released");

        String name = name();
        addRevision(id, "B", 2, name);
        Map<String, Object> body = partBody(name);
        body.put("uomId", uom(0));
        assertThat(update(engineer, id, body).code()).isEqualTo("uom_fixed");
        body = partBody(name);
        body.put("categoryId", category(null, unique("D")));
        assertThat(update(engineer, id, body).code()).isEqualTo("category_fixed");
        assertThat(update(engineer, id, dedicatedBody(name, product(engineer))).code()).isEqualTo("scope_fixed");
        assertThat(deletePart(engineer, id).code()).isEqualTo("part_released");
        assertThat(update(engineer, id, partBody(name())).status()).isEqualTo(200);
    }

    @Test
    void deletesUnreferencedDraft() {
        long id = createPart(name());
        assertThat(delete(engineer, "/api/parts/" + id + "?version=9").code()).isEqualTo("stale_version");
        assertThat(detail(id).path("revisions").size()).isEqualTo(1);
        assertThat(deletePart(engineer, id).status()).isEqualTo(204);
        assertThat(admin.get("/api/parts/" + id).status()).isEqualTo(404);
    }

    // ---- 4.5 歸屬與成品料號 ----

    @Test
    void dedicatedPartNeedsProductAndTeam() {
        long mine = product(engineer);
        long others = product();
        assertThat(engineer.post("/api/parts", dedicatedBody(name())).code()).isEqualTo("product_required");
        assertThat(engineer.post("/api/parts", dedicatedBody(name(), others)).code()).isEqualTo("not_in_team");
        assertThat(engineer.post("/api/parts", dedicatedBody(name(), mine, 0L)).code()).isEqualTo("product_not_found");
        Map<String, Object> common = partBody(name());
        common.put("productIds", List.of(mine));
        assertThat(engineer.post("/api/parts", common).code()).isEqualTo("product_not_allowed");

        long id = createPart(dedicatedBody(name(), mine, others));
        for (long p : List.of(mine, others)) {
            assertThat(admin.get("/api/parts?productId=" + p).body().path("items").findValuesAsString("partNumber"))
                    .contains(number(id));
        }
        ApiClient outsider = loginAs("RD_ENGINEER");
        assertThat(update(outsider, id, partBody(name())).code()).isEqualTo("not_in_team");
        assertThat(outsider.get("/api/parts/" + id).body().path("canEdit").asBoolean()).isFalse();
        // 未發行時由工程師改為共用
        assertThat(update(engineer, id, partBody(name())).body().path("products").size()).isZero();
        assertThat(delete(lead, "/api/products/" + others + "?version=1").status()).isEqualTo(204);
        createPart(dedicatedBody(name(), mine));
        assertThat(delete(lead, "/api/products/" + mine + "?version=1").code()).isEqualTo("in_use");
    }

    private ApiClient.Response changeScope(ApiClient by, long id, String scope, Long... products) {
        return by.put("/api/parts/" + id + "/scope", Map.of("scope", scope, "productIds", List.of(products), "version",
                detail(id).path("part").path("version").asInt()));
    }

    @Test
    void onlyLeadChangesScopeAfterRelease() {
        long product = product(engineer);
        long id = createPart(dedicatedBody(name(), product));
        assertThat(changeScope(lead, id, "COMMON").code()).isEqualTo("part_not_released");
        release(id, LocalDate.of(2026, 1, 1));
        assertThat(changeScope(engineer, id, "COMMON").status()).isEqualTo(403);
        assertThat(changeScope(lead, id, "DEDICATED").code()).isEqualTo("product_required");
        assertThat(lead.get("/api/parts/" + id).body().path("canChangeScope").asBoolean()).isTrue();
        String number = number(id);
        JsonNode changed = changeScope(lead, id, "COMMON").body();
        assertThat(changed.path("part").path("scope").asString()).isEqualTo("COMMON");
        assertThat(changed.path("part").path("partNumber").asString()).isEqualTo(number);
        assertThat(changed.path("revisions").size()).isEqualTo(1);
        JsonNode log = lead.get("/api/audit-logs/subjects/PART/" + id).body().path("items").get(0);
        assertThat(log.path("action").asString()).isEqualTo("SCOPE_CHANGED");
        assertThat(log.path("beforeData").path("products").size()).isEqualTo(1);
    }

    @Test
    void productItemMustStayDedicated() {
        long product = product(engineer);
        long another = product(engineer);
        String items = "/api/products/" + product + "/items";
        long common = createPart(name());
        assertThat(lead.post(items, Map.of("partId", common)).code()).isEqualTo("item_must_be_dedicated");
        long id = createPart(dedicatedBody(name(), product, another));
        assertThat(engineer.post(items, Map.of("partId", id)).status()).isEqualTo(403);
        assertThat(lead.post(items, Map.of("partId", id)).status()).isEqualTo(204);
        assertThat(lead.post("/api/products/" + another + "/items", Map.of("partId", id)).code()).isEqualTo("item_taken");
        assertThat(admin.get(items).body().path("items").findValuesAsString("code")).containsExactly(number(id));
        assertThat(detail(id).path("itemOf").path("id").asLong()).isEqualTo(product);

        assertThat(update(engineer, id, partBody(name())).code()).isEqualTo("is_product_item");
        assertThat(update(engineer, id, dedicatedBody(name(), another)).code()).isEqualTo("is_product_item");
        var rejected = deletePart(engineer, id);
        assertThat(rejected.code()).isEqualTo("in_use");
        assertThat(rejected.body().path("detail").asString()).contains("的成品料號");
        release(id, LocalDate.of(2026, 1, 1));
        assertThat(changeScope(lead, id, "COMMON").code()).isEqualTo("is_product_item");
        assertThat(changeScope(lead, id, "DEDICATED", product).status()).isEqualTo(200);

        assertThat(delete(lead, items + "/" + id).status()).isEqualTo(204);
        assertThat(delete(lead, items + "/" + id).status()).isEqualTo(404);
        assertThat(changeScope(lead, id, "COMMON").status()).isEqualTo(200);
        JsonNode log = lead.get("/api/audit-logs/subjects/PRODUCT/" + product).body().path("items").get(0);
        assertThat(log.path("beforeData").path("items").size()).isEqualTo(1);
        assertThat(log.path("afterData").path("items").size()).isZero();
    }

    // ---- 4.8 查詢 ----

    @Test
    void currentRevisionFollowsDate() {
        LocalDate today = BusinessDate.today();
        long id = createPart(name());
        String uri = "/api/parts/" + id + "/current-revision";
        assertThat(engineer.get(uri).status()).as("草稿不是現行版次").isEqualTo(404);
        release(id, today.minusDays(10));
        addRevision(id, "B", 2, name());
        release(id, today.plusDays(7));
        assertThat(detail(id).path("revisions").findValuesAsString("state")).containsExactly("PENDING", "CURRENT");
        assertThat(engineer.get(uri).body().path("rev").asString()).isEqualTo("A");
        assertThat(engineer.get(uri + "?date=" + today.plusDays(6)).body().path("rev").asString()).isEqualTo("A");
        assertThat(engineer.get(uri + "?date=" + today.plusDays(7)).body().path("rev").asString()).isEqualTo("B");
        assertThat(engineer.get(uri + "?date=" + today.minusDays(11)).status()).isEqualTo(404);
    }

    @Test
    void historyMarksSupersededRevisions() {
        LocalDate today = BusinessDate.today();
        long id = createPart(name());
        release(id, today.minusDays(10));
        addRevision(id, "B", 2, name());
        release(id, today);
        addRevision(id, "C", 3, name());
        JsonNode revisions = detail(id).path("revisions");
        assertThat(revisions.findValuesAsString("rev")).containsExactly("C", "B", "A");
        assertThat(revisions.findValuesAsString("state")).containsExactly("DRAFT", "CURRENT", "SUPERSEDED");
    }

    private List<String> search(String query) {
        return admin.get("/api/parts?size=100&categoryId=" + categoryId + query).body().path("items")
                .findValuesAsString("partNumber");
    }

    @Test
    void filtersCanBeCombined() {
        LocalDate today = BusinessDate.today();
        long child = category(categoryId, unique("D"));
        long product = product(engineer);
        Map<String, Object> body = partBody("厚膜電阻" + name());
        body.put("specification", "10K-Ohm 0603");
        long resistor = createPart(body);
        body = dedicatedBody("碳膜電阻" + name(), product);
        body.put("source", "MAKE");
        body.put("categoryId", child);
        long made = createPart(body);
        long released = createPart(name());
        release(released, today);
        long pending = createPart(name());
        release(pending, today.plusDays(1));
        long obsolete = createPart(name());
        release(obsolete, today.minusDays(5));
        obsolete(obsolete, today);

        assertThat(search("")).as("包含下層分類").hasSize(5);
        assertThat(search("&keyword=" + enc("電阻"))).containsExactlyInAnyOrder(number(resistor), number(made));
        assertThat(search("&source=BUY&keyword=" + enc("電阻"))).containsExactly(number(resistor));
        assertThat(search("&keyword=" + enc("１０k ohm"))).containsExactly(number(resistor));
        assertThat(search("&keyword=" + number(made).toLowerCase().replace("-", ""))).containsExactly(number(made));
        assertThat(search("&scope=DEDICATED")).containsExactly(number(made));
        assertThat(search("&productId=" + product)).containsExactly(number(made));
        assertThat(search("&state=DRAFT")).containsExactlyInAnyOrder(number(resistor), number(made));
        assertThat(search("&state=CURRENT")).containsExactly(number(released));
        assertThat(search("&state=PENDING")).containsExactly(number(pending));
        assertThat(search("&state=OBSOLETE")).containsExactly(number(obsolete));
        assertThat(search("&state=DRAFT&scope=COMMON&source=MAKE")).isEmpty();

        // 改版期間以新舊內容都找得到，並標示現行版次
        String newName = name();
        addRevision(released, "B", 2, newName);
        JsonNode row = admin.get("/api/parts?keyword=" + newName).body().path("items").get(0);
        assertThat(row.path("rev").asString()).isEqualTo("B");
        assertThat(row.path("state").asString()).isEqualTo("DRAFT");
        assertThat(row.path("currentRev").asString()).isEqualTo("A");
        assertThat(search("&state=CURRENT")).containsExactly(number(released));

        JsonNode page = admin.get("/api/parts?size=2&page=3&categoryId=" + categoryId).body();
        assertThat(page.path("total").asInt()).isEqualTo(5);
        assertThat(page.path("items").size()).isEqualTo(1);
    }

    private static String enc(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    // ---- 並行 ----

    @Test
    void concurrentCreationGetsDifferentNumbers() throws Exception {
        List<ApiClient.Response> results = together(List.of(partBody(name()), partBody(name()), partBody(name())));
        assertThat(results).allMatch(r -> r.status() == 201);
        assertThat(results.stream().map(r -> r.body().path("part").path("partNumber").asString()).distinct()).hasSize(3);
    }

    @Test
    void concurrentCreationOfSamePartSucceedsOnce() throws Exception {
        String name = name();
        List<ApiClient.Response> results = together(List.of(partBody(name), partBody(name), partBody(name.toUpperCase())));
        assertThat(results.stream().filter(r -> r.status() == 201)).hasSize(1);
        assertThat(results.stream().filter(r -> "duplicate_part".equals(r.code()))).hasSize(2);
    }

    private List<ApiClient.Response> together(List<Map<String, Object>> bodies) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(bodies.size());
        try {
            List<Future<ApiClient.Response>> futures = new ArrayList<>();
            for (Map<String, Object> body : bodies) {
                ApiClient client = loginAs("RD_ENGINEER");
                client.get("/api/auth/me");
                futures.add(pool.submit(() -> {
                    start.await();
                    return client.post("/api/parts", body);
                }));
            }
            start.countDown();
            List<ApiClient.Response> results = new ArrayList<>();
            for (Future<ApiClient.Response> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }
}
