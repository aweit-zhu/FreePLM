package com.freeplm.bom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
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
import tools.jackson.databind.JsonNode;

/** BOM 的建立與明細編輯，以及循環與歸屬的檢查。 */
class BomTest extends BomFixture {

    // ---- 建立 ----

    @Test
    void onlyMadePartsHaveOneBom() {
        long part = make();
        JsonNode created = created(engineer.post("/api/parts/" + part + "/bom", null));
        assertThat(created.path("revisions").path(0).path("rev").asString()).isEqualTo("A");
        assertThat(created.path("content").path("baseQuantity").asInt()).isEqualTo(1);
        assertThat(created.path("checkout").path("userId").isNull()).as("在庫").isTrue();
        assertThat(detail(part).path("revisions").path(0).path("iterationNo").asInt()).isEqualTo(1);
        assertThat(detail(part).path("bomId").asLong()).isEqualTo(created.path("bom").path("id").asLong());

        assertThat(engineer.post("/api/parts/" + part + "/bom", null).code()).isEqualTo("bom_exists");
        assertThat(engineer.post("/api/parts/" + createPart(name()) + "/bom", null).code()).isEqualTo("not_made");
        assertThat(admin.post("/api/parts/" + make() + "/bom", null).status()).isEqualTo(403);
        assertThat(loginAs("RD_ENGINEER").post("/api/parts/" + make(product(engineer)) + "/bom", null).code())
                .isEqualTo("not_in_team");
    }

    @Test
    void partAndBomAreCheckedOutSeparately() {
        long part = make();
        long bom = createBom(part);
        ApiClient other = loginAs("RD_ENGINEER");
        assertThat(engineer.post("/api/versions/PART/" + revisionId(part) + "/checkout", null).status()).isEqualTo(204);
        assertThat(act(other, bom, "checkout", null).status()).isEqualTo(204);
        assertThat(saveBom(engineer, bom, bomBody(List.of())).code()).isEqualTo("checked_out");
        assertThat(saveBom(other, bom, bomBody(lines(createPart(name())))).status()).isEqualTo(200);
        assertThat(bom(engineer, bom).path("content").path("lines").size()).as("他人只看到已入庫內容").isZero();
        assertThat(act(other, bom, "checkin", Map.of()).body().path("version").asString()).isEqualTo("A.2");
        assertThat(bom(engineer, bom).path("content").path("lines").size()).isEqualTo(1);
        assertThat(revisionId(part)).isEqualTo(revisionId(part));
        assertThat(detail(part).path("revisions").path(0).path("iterationNo").asInt()).as("零件版次不變").isEqualTo(1);
    }

    @Test
    void listShowsCheckout() {
        long part = make();
        long bom = createBom(part);
        ok(act(engineer, bom, "checkout", null));
        String uri = "/api/boms?keyword=" + number(part);
        JsonNode row = admin.get(uri + "&checkedOut=true").body().path("items").path(0);
        assertThat(row.path("id").asLong()).isEqualTo(bom);
        assertThat(row.path("checkedOutBy").asLong()).isEqualTo(userId(engineer));
        assertThat(admin.get(uri + "&checkedOut=false").body().path("total").asInt()).isZero();
        assertThat(admin.get(uri + "&state=DRAFT").body().path("total").asInt()).isEqualTo(1);
        assertThat(admin.get(uri + "&state=CURRENT").body().path("total").asInt()).isZero();
    }

    // ---- 明細 ----

    @Test
    void savesWholeContent() {
        long bom = createBom(make());
        long main = createPart(name());
        long first = createPart(name());
        long second = createPart(name());
        Map<String, Object> body = bomBody(List.of(line(20, createPart(name()), 1),
                with(with(with(line(10, main, 2), "referenceDesignator", "R1, R2"), "remark", "靠近接頭"), "substitutes",
                        List.of(substitute(second, 1), substitute(first, 3)))));
        body.put("description", "量產用");
        body.put("baseQuantity", 100);
        ok(edit(bom, body));
        JsonNode content = bom(engineer, bom).path("content");
        assertThat(content.path("description").asString()).isEqualTo("量產用");
        assertThat(content.path("baseQuantity").asInt()).isEqualTo(100);
        JsonNode line = content.path("lines").path(0);
        assertThat(line.path("lineNo").asInt()).as("依項次排序").isEqualTo(10);
        assertThat(line.path("referenceDesignator").asString()).isEqualTo("R1, R2");
        assertThat(line.path("remark").asString()).isEqualTo("靠近接頭");
        assertThat(line.path("substitutes").findValuesAsString("partId")).containsExactly("" + second, "" + first);
        assertThat(bom(engineer, bom).path("components").findValuesAsString("partNumber")).contains(number(main), number(first));
        JsonNode audit = admin.get("/api/audit-logs/subjects/BOM/" + bom).body().path("items").path(0);
        assertThat(audit.path("action").asString()).isEqualTo("CHECKED_IN");
        assertThat(audit.path("afterData").path("lines").toString()).contains(number(main), "用量 2");
    }

    @Test
    void invalidLinesAreRejected() {
        long bom = createBom(make());
        long part = createPart(name());
        long other = createPart(name());
        ok(act(engineer, bom, "checkout", null));
        assertInvalid(bom, List.of(line(10, part, 0)), "lines[0].quantity", "invalid_quantity");
        assertInvalid(bom, List.of(line(10, part, 0.5)), "lines[0].quantity", "uom_precision");
        assertInvalid(bom, List.of(line(10, part, 1), line(10, other, 1)), "lines[1].lineNo", "duplicate_line_no");
        assertInvalid(bom, List.of(line(10, 0, 1)), "lines[0].partId", "part_not_found");
        assertInvalid(bom, List.of(with(line(10, part, 1), "substitutes", List.of(substitute(part, 1)))),
                "lines[0].substitutes[0].partId", "same_as_main");
        assertInvalid(bom, List.of(with(line(10, part, 1), "substitutes", List.of(substitute(other, 1), substitute(other, 1)))),
                "lines[0].substitutes[1].partId", "duplicate_substitute");
        Response duplicate = saveBom(engineer, bom, bomBody(List.of(line(10, part, 1), line(20, part, 1))));
        assertThat(duplicate.code()).isEqualTo("duplicate_component");
        assertThat(duplicate.body().path("detail").asString()).contains("項次 10");
        for (Object base : List.of(0, -1, 1.5)) {
            Map<String, Object> body = bomBody(List.of());
            body.put("baseQuantity", base);
            assertThat(saveBom(engineer, bom, body).status()).as("基準數量 %s", base).isEqualTo(400);
        }
        assertThat(bom(engineer, bom).path("content").path("lines").size()).as("有錯誤時不儲存").isZero();
    }

    private void assertInvalid(long bom, List<Map<String, Object>> lines, String field, String code) {
        Response r = saveBom(engineer, bom, bomBody(lines));
        assertThat(r.status()).isEqualTo(422);
        assertThat(errors(r).path(0).path("field").asString()).isEqualTo(field);
        assertThat(errors(r).path(0).path("code").asString()).isEqualTo(code);
    }

    @Test
    void obsoletePartsCannotBeAdded() {
        long bom = createBom(make());
        long used = createPart(name());
        ok(edit(bom, bomBody(lines(used))));
        long stopped = createPart(name());
        long scheduled = createPart(name());
        obsolete(used, JAN);
        obsolete(stopped, JAN);
        obsolete(scheduled, LocalDate.now().plusMonths(1));
        for (long id : new long[] {stopped, scheduled}) {
            assertThat(edit(bom, bomBody(lines(id))).code()).isEqualTo("part_obsolete");
            assertThat(edit(bom, bomBody(List.of(with(line(10, used, 1), "substitutes", List.of(substitute(id, 1))))))
                    .code()).as("替代料").isEqualTo("part_obsolete");
        }
        assertThat(edit(bom, bomBody(List.of(line(10, used, 2)))).status()).as("原本就在 BOM 中的可以繼續編輯").isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {"R1、R2、R3|2|3", "R1-R3|3|-", "R1 - R3, C5|3|4", "R1-3|2|3",
            "C1，C2 C3;C4|4|-", "R1~R10|1|10", "-|5|-", "R1-C3|2|1"})
    void designatorCountIsOnlyAReminder(String designator, int quantity, String counted) {
        long bom = createBom(make());
        long part = createPart(name());
        ok(act(engineer, bom, "checkout", null));
        Response saved = saveBom(engineer, bom,
                bomBody(List.of(with(line(10, part, quantity), "referenceDesignator", designator))));
        assertThat(saved.status()).isEqualTo(200);
        JsonNode warnings = saved.body().path("warnings");
        if (counted == null) {
            assertThat(warnings.size()).isZero();
        } else {
            assertThat(warnings.path(0).path("message").asString()).isEqualTo("位號有 " + counted + " 個，但用量為 " + quantity);
        }
        ok(act(engineer, bom, "checkin", Map.of()));
        assertThat(bom(admin, bom).path("warnings")).isEqualTo(warnings);
    }

    @Test
    void attributesBelongToBomAndLines() {
        long onBom = attribute("BOM");
        long onLine = attribute("BOM_LINE");
        try {
            long bom = createBom(make());
            long part = createPart(name());
            Map<String, Object> body = bomBody(
                    List.of(with(line(10, part, 1), "attributes", Map.of(Long.toString(onLine), "3.50"))));
            body.put("attributes", Map.of(Long.toString(onBom), "7"));
            ok(edit(bom, body));
            JsonNode detail = bom(engineer, bom);
            assertThat(detail.path("content").path("attributes").path("" + onBom).decimalValue()).isEqualByComparingTo("7");
            assertThat(detail.path("content").path("lines").path(0).path("attributes").path("" + onLine).decimalValue())
                    .isEqualByComparingTo("3.5");
            assertThat(detail.path("lineAttributes").findValuesAsString("id")).contains("" + onLine);
            Response bad = edit(bom, bomBody(List.of(with(line(10, part, 1), "attributes", Map.of(Long.toString(onLine), "x")))));
            assertThat(errors(bad).path(0).path("field").asString()).isEqualTo("lines[0].attributes." + onLine);

            ok(edit(bom, bomBody(lines())));
            for (long id : new long[] {onBom, onLine}) {
                assertThat(delete(admin, "/api/settings/attributes/" + id + "?version=1").code()).as("小版本仍有內容")
                        .isEqualTo("attribute_in_use");
            }
        } finally {
            jdbc.sql("UPDATE custom_attribute SET is_active = false").update();
        }
    }

    private long attribute(String target) {
        return created(admin.post("/api/settings/attributes",
                Map.of("target", target, "label", unique("屬性"), "dataType", "NUMBER", "required", false))).path("id").asLong();
    }

    @Test
    void releasedBomIsImmutable() {
        long bom = bomOf(make(), lines(createPart(name())));
        releaseBom(bom, JAN);
        Response denied = act(engineer, bom, "checkout", null);
        assertThat(denied.code()).isEqualTo("revision_released");
        assertThat(denied.body().path("detail").asString()).contains("BOM Apply");
        for (String sql : List.of("UPDATE bom_line SET quantity = 9 WHERE bom_revision_id IN "
                + "(SELECT id FROM bom_revision WHERE bom_id = ?)", "DELETE FROM bom_revision WHERE bom_id = ?",
                "INSERT INTO bom_substitute (bom_line_id, substitute_part_id, priority, quantity) SELECT l.id, l.child_part_id, 1, 1 "
                        + "FROM bom_line l JOIN bom_revision r ON r.id = l.bom_revision_id WHERE r.bom_id = ?")) {
            assertThatThrownBy(() -> jdbc.sql(sql).param(bom).update()).as(sql).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("已發行的版次不能修改");
        }
    }

    @Test
    void usedPartCannotBeDeleted() {
        long parent = make();
        long child = createPart(name());
        long bom = bomOf(parent, lines(child));
        Response used = deletePart(engineer, child);
        assertThat(used.code()).isEqualTo("in_use");
        assertThat(used.body().path("detail").asString()).contains(number(parent));

        ApiClient other = loginAs("RD_ENGINEER");
        ok(act(other, bom, "checkout", null));
        assertThat(deletePart(engineer, parent).code()).as("BOM 由他人出庫").isEqualTo("checked_out");
        ok(act(other, bom, "cancel", null));
        ok(deletePart(engineer, parent));
        assertThat(admin.get("/api/boms/" + bom).status()).isEqualTo(404);
        ok(deletePart(engineer, child));
    }

    // ---- 循環 ----

    @Test
    void cyclesAreRejectedWithPath() {
        long a = make();
        long b = make();
        long c = make();
        long bomA = bomOf(a, lines(b));
        bomOf(b, lines(c));
        long bomC = createBom(c);

        assertThat(edit(bomC, bomBody(lines(c))).body().path("detail").asString()).as("直接")
                .contains(number(c) + " → " + number(c));
        Response indirect = edit(bomC, bomBody(lines(createPart(name()), a)));
        assertThat(indirect.code()).isEqualTo("bom_cycle");
        assertThat(indirect.body().path("detail").asString())
                .contains(String.join(" → ", number(c), number(a), number(b), number(c)));
        assertThat(errors(indirect).path(0).path("field").asString()).isEqualTo("lines[1].partId");

        Response substitute = edit(bomC,
                bomBody(List.of(with(line(10, createPart(name()), 1), "substitutes", List.of(substitute(a, 1))))));
        assertThat(substitute.code()).as("加入的是替代料").isEqualTo("bom_cycle");
        assertThat(errors(substitute).path(0).path("field").asString()).isEqualTo("lines[0].substitutes[0].partId");

        // B 改為 A 的替代料後，仍視為使用
        ok(edit(bomA, bomBody(List.of(with(line(10, createPart(name()), 1), "substitutes", List.of(substitute(b, 1)))))));
        assertThat(edit(bomC, bomBody(lines(a))).code()).as("經過既有的替代料").isEqualTo("bom_cycle");
    }

    @Test
    void cycleCheckCoversEveryActiveRevision() {
        long a = make();
        long b = make();
        long bomA = bomOf(a, lines(b));
        releaseBom(bomA, JAN);
        reviseBom(bomA, "B", 2);
        long bomB = createBom(b);
        assertThat(edit(bomB, bomBody(lines(a))).code()).as("B 版草稿已移除，但 A 版仍是現行").isEqualTo("bom_cycle");
        releaseBom(bomA, LocalDate.now().plusMonths(1));
        assertThat(edit(bomB, bomBody(lines(a))).code()).as("B 版尚未生效").isEqualTo("bom_cycle");
        jdbc.sql("UPDATE bom SET obsolete_from = ? WHERE id = ?").params(JAN, bomA).update();
        ok(edit(bomB, bomBody(lines(a))));
    }

    @Test
    void supersededRevisionDoesNotCount() {
        long a = make();
        long b = make();
        long bomA = bomOf(a, lines(b));
        releaseBom(bomA, JAN);
        reviseBom(bomA, "B", 2);
        releaseBom(bomA, LocalDate.of(2026, 2, 1));
        ok(edit(createBom(b), bomBody(lines(a))));
    }

    @Test
    void failedCheckinKeepsWorkingCopy() {
        long a = make();
        long b = make();
        long bomA = createBom(a);
        ok(act(engineer, bomA, "checkout", null));
        ok(saveBom(engineer, bomA, bomBody(lines(b))));
        ApiClient other = loginAs("RD_ENGINEER");
        long bomB = createBom(b);
        ok(act(other, bomB, "checkout", null));
        ok(saveBom(other, bomB, bomBody(lines(a))));
        ok(act(other, bomB, "checkin", Map.of()));
        assertThat(act(engineer, bomA, "checkin", Map.of()).code()).isEqualTo("bom_cycle");
        JsonNode kept = bom(engineer, bomA);
        assertThat(kept.path("checkout").path("mine").asBoolean()).isTrue();
        assertThat(kept.path("content").path("lines").size()).isEqualTo(1);
    }

    @Test
    void concurrentCheckinsCannotFormCycle() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 5; round++) {
                long a = make();
                long b = make();
                long[] boms = {createBom(a), createBom(b)};
                ApiClient other = loginAs("RD_ENGINEER");
                ApiClient[] people = {engineer, other};
                ok(act(engineer, boms[0], "checkout", null));
                ok(act(other, boms[1], "checkout", null));
                ok(saveBom(engineer, boms[0], bomBody(lines(b))));
                ok(saveBom(other, boms[1], bomBody(lines(a))));
                String[] uris = new String[2];
                for (int i = 0; i < 2; i++) {
                    uris[i] = "/api/versions/BOM/" + bom(admin, boms[i]).path("revisionId").asLong() + "/checkin";
                }
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> results = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    int n = i;
                    results.add(pool.submit(() -> {
                        start.await();
                        return people[n].post(uris[n], Map.of()).status();
                    }));
                }
                start.countDown();
                assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 422);
            }
        } finally {
            pool.shutdown();
        }
    }

    // ---- 歸屬 ----

    /** 上層與子零件的適用產品：- 為共用，A、B、AB 為專用。 */
    @ParameterizedTest
    @CsvSource({"-,-,true", "-,A,false", "A,-,true", "A,A,true", "A,B,false", "A,AB,true", "AB,A,false", "AB,AB,true"})
    void scopeRules(String parent, String child, boolean accepted) {
        Map<Character, Long> products = Map.of('A', product(engineer), 'B', product(engineer));
        long parentId = make(scope(parent, products));
        long childId = make(scope(child, products));
        long common = createPart(name());
        long bom = createBom(parentId);
        List<List<Map<String, Object>>> uses = List.of(lines(childId),
                List.of(with(line(10, common, 1), "substitutes", List.of(substitute(childId, 1)))));
        for (List<Map<String, Object>> lines : uses) {
            Response r = edit(bom, bomBody(lines));
            if (accepted) {
                ok(r);
            } else {
                assertThat(r.code()).isEqualTo("scope_mismatch");
                assertThat(r.body().path("detail").asString()).contains(number(childId), "調整零件歸屬");
            }
        }
    }

    private static Long[] scope(String text, Map<Character, Long> products) {
        return text.equals("-") ? new Long[0] : text.chars().mapToObj(c -> products.get((char) c)).toArray(Long[]::new);
    }

    @Test
    void scopeChangeMustKeepBomsValid() {
        long productA = product(engineer);
        long productB = product(engineer);
        long parentB = make(productB);
        long child = make(productA, productB);
        bomOf(parentB, lines(child));
        long module = make(productA);
        bomOf(module, lines(child));

        // 尚未發行：出庫編輯時檢查
        Response shrink = update(engineer, child, dedicatedBody(name(), productA));
        assertThat(shrink.code()).isEqualTo("scope_breaks_parent");
        assertThat(shrink.body().path("detail").asString()).contains(number(parentB)).doesNotContain(number(module));
        assertThat(update(engineer, module, partBody(name())).code()).isEqualTo("scope_breaks_child");

        // 已發行：由研發主管變更
        release(child, JAN);
        release(module, JAN);
        assertThat(changeScope(child, productA).code()).isEqualTo("scope_breaks_parent");
        Response widen = changeScope(module);
        assertThat(widen.code()).isEqualTo("scope_breaks_child");
        assertThat(widen.body().path("detail").asString()).contains(number(child));
        ok(changeScope(child));
        ok(changeScope(module));
    }

    private Response changeScope(long partId, Long... products) {
        return lead.put("/api/parts/" + partId + "/scope", Map.of("scope", products.length == 0 ? "COMMON" : "DEDICATED",
                "productIds", List.of(products), "version", detail(partId).path("part").path("version").asInt()));
    }

    /** 編輯期間子零件的歸屬改變，入庫時以最新資料檢查。 */
    @Test
    void checkinUsesLatestScope() {
        long productA = product(engineer);
        long parent = make();
        long child = createPart(name());
        long bom = createBom(parent);
        ok(act(engineer, bom, "checkout", null));
        ok(saveBom(engineer, bom, bomBody(lines(child))));
        ok(update(engineer, child, dedicatedBody(name(), productA)));
        assertThat(act(engineer, bom, "checkin", Map.of()).code()).isEqualTo("scope_mismatch");
    }

    // ---- 小版本 ----

    @Test
    void comparesIterations() {
        long bom = createBom(make());
        long kept = createPart(name());
        long removed = createPart(name());
        long added = createPart(name());
        ok(edit(bom, bomBody(List.of(line(10, kept, 2), line(20, removed, 1)))));
        Map<String, Object> body = bomBody(List.of(line(10, kept, 3), line(30, added, 1)));
        body.put("baseQuantity", 10);
        ok(edit(bom, body));
        JsonNode iterations = engineer.get("/api/versions/BOM/iterations?subjectId=" + bom).body();
        JsonNode result = engineer.get("/api/versions/BOM/compare?left=" + iterations.get(1).path("id").asLong()
                + "&right=" + iterations.get(0).path("id").asLong()).body().path("comparison");
        Map<String, String> changes = new HashMap<>();
        for (JsonNode i : result.path("items")) {
            changes.put(i.path("label").asString().split(" ")[0], i.path("change").asString());
        }
        assertThat(changes).isEqualTo(Map.of(number(kept), "CHANGED", number(removed), "REMOVED", number(added), "ADDED"));
        assertThat(changed(result.path("items").get(0).path("fields"))).containsExactly("用量 2 → 3");
        assertThat(changed(result.path("fields"))).containsExactly("基準數量 1 → 10");
    }

    static List<String> changed(JsonNode fields) {
        List<String> changes = new ArrayList<>();
        for (JsonNode f : fields) {
            if (f.path("changed").asBoolean()) {
                changes.add(f.path("label").asString() + " " + f.path("left").asString() + " → " + f.path("right").asString());
            }
        }
        return changes;
    }

    @Test
    void sameQuantityInAnotherFormIsNotAChange() {
        uomId = uom(2);
        long bom = createBom(make());
        long part = createPart(name());
        ok(edit(bom, bomBody(List.of(line(10, part, 1.5)))));
        ok(act(engineer, bom, "checkout", null));
        ok(saveBom(engineer, bom, bomBody(List.of(line(10, part, "1.50")))));
        assertThat(act(engineer, bom, "checkin", Map.of()).body().path("changed").asBoolean()).isFalse();
    }
}
