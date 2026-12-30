package com.freeplm.bom;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 展開、反查、版次比較與產品的零件彙總。 */
class StructureTest extends BomFixture {

    private static final LocalDate MAR = LocalDate.of(2026, 3, 1);

    private JsonNode expand(long partId, String query) {
        return admin.get("/api/parts/" + partId + "/structure" + query).body();
    }

    private static JsonNode row(JsonNode rows, long partId) {
        for (JsonNode r : rows) {
            if (r.path("partId").asLong() == partId) {
                return r;
            }
        }
        throw new AssertionError("沒有零件 " + partId + "：" + rows);
    }

    private static BigDecimal total(JsonNode rows, long partId) {
        return row(rows, partId).path("totalQuantity").decimalValue();
    }

    @Test
    void multipliesQuantitiesAndDividesByBase() {
        long product = make();
        long module = make();
        long screw = createPart(name());
        long label = createPart(name());
        long moduleBom = bomOf(module, List.of(line(10, screw, 3)));
        bomOf(product, List.of(line(10, module, 2), line(20, label, 1)));
        JsonNode rows = expand(product, "?working=true");
        assertThat(rows.findValuesAsString("partId")).as("依階層順序").containsExactly("" + product, "" + module, "" + screw, "" + label);
        assertThat(rows.findValuesAsString("level")).containsExactly("0", "1", "2", "1");
        assertThat(total(rows, screw)).isEqualByComparingTo("6");

        Map<String, Object> body = bomBody(List.of(line(10, screw, 250)));
        body.put("baseQuantity", 100);
        ok(edit(moduleBom, body));
        rows = expand(product, "?working=true");
        assertThat(total(rows, screw)).as("2 × 250 ÷ 100").isEqualByComparingTo("5");
        assertThat(row(rows, screw).path("quantity").decimalValue()).isEqualByComparingTo("250");
        assertThat(total(expand(module, "?working=true"), screw)).isEqualByComparingTo("2.5");
    }

    @Test
    void repeatedDivisionDoesNotLosePrecision() {
        long top = make();
        long middle = make();
        long leaf = createPart(name());
        Map<String, Object> body = bomBody(List.of(line(10, middle, 1)));
        body.put("baseQuantity", 3);
        ok(edit(createBom(top), body));
        bomOf(middle, List.of(line(10, leaf, 3)));
        assertThat(total(expand(top, "?working=true"), leaf)).isEqualByComparingTo("1");
    }

    @Test
    void usesRevisionsOfTheDate() {
        long product = make();
        long screw = createPart(name());
        long bom = bomOf(product, List.of(line(10, screw, 2)));
        assertThat(expand(product, "").size()).as("尚未發行").isEqualTo(1);
        assertThat(expand(product, "").path(0).path("partVersion").isNull()).as("無有效版次").isTrue();

        releaseBom(bom, JAN);
        release(product, JAN);
        reviseBom(bom, "B", 2);
        ok(edit(bom, bomBody(List.of(line(10, screw, 5)))));
        releaseBom(bom, MAR);
        release(screw, MAR);

        JsonNode february = expand(product, "?date=2026-02-01");
        assertThat(total(february, screw)).as("當時的 A 版").isEqualByComparingTo("2");
        assertThat(february.path(0).path("bomVersion").asString()).isEqualTo("A");
        assertThat(row(february, screw).path("partVersion").isNull()).as("仍列出無有效版次的零件").isTrue();
        assertThat(row(february, screw).path("name").asString()).isNotEmpty();
        assertThat(total(expand(product, "?date=2026-03-01"), screw)).as("生效當天").isEqualByComparingTo("5");
        assertThat(expand(product, "?date=2025-12-31").size()).isEqualTo(1);
        assertThat(row(expand(product, ""), screw).path("partVersion").asString()).as("預設為今天").isEqualTo("A");
    }

    @Test
    void workingModePrefersCheckedInDrafts() {
        long product = make();
        long module = make();
        long screw = createPart(name());
        long nut = createPart(name());
        release(product, JAN);
        releaseBom(bomOf(product, List.of(line(10, module, 1))), JAN);
        long moduleBom = bomOf(module, List.of(line(10, screw, 1)));
        release(module, JAN);
        releaseBom(moduleBom, JAN);
        reviseBom(moduleBom, "B", 2);
        ok(edit(moduleBom, bomBody(List.of(line(10, screw, 4)))));

        ok(act(engineer, moduleBom, "checkout", null));
        ok(saveBom(engineer, moduleBom, bomBody(List.of(line(10, nut, 1)))));
        JsonNode working = expand(product, "?working=true");
        assertThat(total(working, screw)).as("出庫中的修改不列入").isEqualByComparingTo("4");
        assertThat(row(working, module).path("bomVersion").asString()).isEqualTo("B.2");
        assertThat(row(working, module).path("bomReleased").asBoolean()).isFalse();
        assertThat(row(working, module).path("partReleased").asBoolean()).isTrue();
        assertThat(row(working, screw).path("partVersion").asString()).isEqualTo("A.1");
        assertThat(row(working, screw).path("partReleased").asBoolean()).isFalse();
        assertThat(total(expand(product, ""), screw)).as("今天仍為 A 版").isEqualByComparingTo("1");
    }

    @Test
    void substitutesAndAttributesDoNotAffectTotals() {
        long loss = created(admin.post("/api/settings/attributes",
                Map.of("target", "BOM_LINE", "label", unique("損耗率"), "dataType", "NUMBER", "required", false))).path("id").asLong();
        try {
            long product = make();
            long main = createPart(name());
            long first = createPart(name());
            long second = createPart(name());
            bomOf(product, List.of(with(with(line(10, main, 100), "attributes", Map.of(Long.toString(loss), "3")),
                    "substitutes", List.of(substitute(second, 1), substitute(first, 2)))));
            JsonNode rows = expand(product, "?working=true");
            assertThat(rows.size()).as("替代料不另列一階").isEqualTo(2);
            assertThat(total(rows, main)).isEqualByComparingTo("100");
            assertThat(row(rows, main).path("attributes").path("" + loss).asInt()).isEqualTo(3);
            assertThat(row(rows, main).path("substitutes").findValuesAsString("partId")).containsExactly("" + second, "" + first);
        } finally {
            jdbc.sql("UPDATE custom_attribute SET is_active = false").update();
        }
    }

    // ---- 反查 ----

    @Test
    void findsUsagesUpToProducts() {
        long productId = product(engineer);
        long finished = make(productId);
        ok(lead.post("/api/products/" + productId + "/items", Map.of("partId", finished)));
        long module = make();
        long screw = createPart(name());
        long alternative = createPart(name());
        bomOf(finished, lines(module));
        bomOf(module, List.of(with(line(10, screw, 4), "substitutes", List.of(substitute(alternative, 2)))));

        JsonNode direct = admin.get("/api/parts/" + screw + "/where-used").body();
        assertThat(direct.path("usages").findValuesAsString("partId")).containsExactly("" + module);
        assertThat(direct.path("usages").path(0).path("quantity").asInt()).isEqualTo(4);
        assertThat(direct.path("usages").path(0).path("substitute").asBoolean()).isFalse();
        assertThat(direct.path("products").findValuesAsString("id")).containsExactly("" + productId);

        JsonNode multi = admin.get("/api/parts/" + alternative + "/where-used?multi=true").body().path("usages");
        assertThat(multi.size()).isEqualTo(2);
        JsonNode viaModule = row(multi, module);
        assertThat(viaModule.path("substitute").asBoolean()).isTrue();
        assertThat(viaModule.path("quantity").asInt()).isEqualTo(2);
        JsonNode top = row(multi, finished);
        assertThat(top.path("childId").asLong()).isEqualTo(module);
        assertThat(top.path("productItemOf").asString()).isNotEmpty();
        assertThat(admin.get("/api/parts/" + finished + "/where-used").body().path("usages").size()).isZero();
    }

    // ---- 零件版次比較 ----

    @Test
    void comparesPartRevisionsWithTheirBoms() {
        String name = name();
        Map<String, Object> body = partBody(name);
        body.put("source", "MAKE");
        long part = createPart(body);
        long capacitor = createPart(name());
        long a = revisionId(part);
        release(part, JAN);
        long bom = bomOf(part, List.of(line(10, capacitor, 1)));
        releaseBom(bom, JAN);
        reviseBom(bom, "B", 2);
        ok(edit(bom, bomBody(List.of(line(10, capacitor, 2)))));
        addRevision(part, "B", 2, name);
        body.put("specification", "5V 3A");
        ok(update(engineer, part, body));

        String uri = "/api/parts/" + part + "/compare?left=" + a + "&right=" + revisionId(part);
        JsonNode draft = admin.get(uri).body();
        assertThat(draft.path("left").path("bom").path("version").asString()).isEqualTo("A");
        assertThat(draft.path("right").path("bom").path("version").asString()).isEqualTo("B.2");
        assertThat(draft.path("right").path("version").asString()).isEqualTo("B.2");
        assertThat(draft.path("right").path("released").asBoolean()).isFalse();
        assertThat(BomTest.changed(draft.path("part").path("fields")).toString()).contains("規格", "5V 3A");
        assertThat(BomTest.changed(draft.path("bom").path("items").path(0).path("fields"))).containsExactly("用量 1 → 2");

        // 零件 B 版 2 月生效，BOM B 版 3 月才生效，因此仍採用 BOM A 版
        release(part, LocalDate.of(2026, 2, 1));
        releaseBom(bom, MAR);
        JsonNode released = admin.get(uri).body();
        assertThat(released.path("right").path("bom").path("version").asString()).isEqualTo("A");
        assertThat(released.path("bom").path("same").asBoolean()).isTrue();
        assertThat(admin.get("/api/parts/" + part + "/compare?left=" + a + "&right=" + a).body().path("part").path("same")
                .asBoolean()).isTrue();
        assertThat(admin.get("/api/parts/" + capacitor + "/compare?left=" + a + "&right=" + a).status()).isEqualTo(404);
    }

    @Test
    void comparesDocumentsEffectiveForEachPartRevision() {
        String name = name();
        long part = createPart(name);
        long a = revisionId(part);
        String empty = "/api/parts/" + part + "/compare?left=" + a + "&right=" + a;
        assertThat(admin.get(empty).body().path("documents").path("items")).isEmpty();
        release(part, JAN);
        addRevision(part, "B", 2, name);
        String drawing = document(part, "A", JAN);
        documentRevision(drawing, "B", 2, MAR);
        document(part, "A", LocalDate.of(2026, 2, 1));

        // 零件 B 版 2 月生效：圖面仍為 A 版，另一份文件為新增
        release(part, LocalDate.of(2026, 2, 1));
        String uri = "/api/parts/" + part + "/compare?left=" + a + "&right=" + revisionId(part);
        JsonNode items = admin.get(uri).body().path("documents").path("items");
        assertThat(items).hasSize(2);
        assertThat(items.path(0).path("label").asString()).startsWith(drawing);
        assertThat(items.path(0).path("change").asString()).isEqualTo("SAME");
        assertThat(items.path(1).path("change").asString()).isEqualTo("ADDED");

        // 零件 C 版尚未發行，採用最後入庫的內容
        addRevision(part, "C", 3, name);
        jdbc.sql("INSERT INTO document_revision (document_id, rev, rev_seq, name) SELECT id, 'C', 3, '圖' FROM document "
                + "WHERE document_number = ?").params(drawing).update();
        JsonNode draft = admin.get("/api/parts/" + part + "/compare?left=" + a + "&right=" + revisionId(part)).body()
                .path("documents").path("items").path(0);
        assertThat(BomTest.changed(draft.path("fields"))).containsExactly("版次 A → C.1（未發行）");
    }

    private String document(long part, String rev, LocalDate from) {
        String number = unique("DWG-");
        jdbc.sql("INSERT INTO document (document_number, type) VALUES (?, 'DRAWING')").params(number).update();
        jdbc.sql("INSERT INTO part_document (part_id, document_id) SELECT ?, id FROM document WHERE document_number = ?")
                .params(part, number).update();
        documentRevision(number, rev, 1, from);
        return number;
    }

    private void documentRevision(String number, String rev, int seq, LocalDate from) {
        jdbc.sql("INSERT INTO document_revision (document_id, rev, rev_seq, name, status, effective_from) "
                + "SELECT id, ?, ?, '圖', 'RELEASED', ? FROM document WHERE document_number = ?").params(rev, seq, from, number).update();
    }

    // ---- 產品與專案的零件 ----

    @Test
    void summarisesPartsOfProductsAndProjects() {
        long first = product(engineer);
        long second = product(engineer);
        long finished = make(first);
        long module = make();
        long screw = createPart(name());
        long alternative = createPart(name());
        long unused = createPart(name());
        long other = make(second);
        long both = make(first, second);
        bomOf(finished, lines(module));
        bomOf(module, List.of(with(line(10, screw, 1), "substitutes", List.of(substitute(alternative, 1)))));

        assertThat(partIds("productId=" + first)).isEqualTo(Set.of(finished, both));
        assertThat(partIds("productId=" + first + "&includeShared=true"))
                .isEqualTo(Set.of(finished, both, module, screw, alternative)).doesNotContain(unused);
        assertThat(partIds("productId=" + first + "&includeShared=true&scope=COMMON")).isEqualTo(Set.of(module, screw, alternative));

        long project = created(lead.post("/api/projects", Map.of("code", unique("PJ-"), "name", "測試專案", "startDate",
                "2026-01-01", "endDate", "2027-01-01", "productIds", List.of(first, second), "managerId", userId(lead))))
                .path("project").path("id").asLong();
        assertThat(partIds("projectId=" + project)).isEqualTo(Set.of(finished, both, other));
        assertThat(partIds("projectId=" + project + "&includeShared=true"))
                .isEqualTo(Set.of(finished, both, other, module, screw, alternative));
    }

    private Set<Long> partIds(String query) {
        JsonNode page = admin.get("/api/parts?size=100&" + query).body();
        Set<Long> ids = new HashSet<>();
        page.path("items").forEach(r -> ids.add(r.path("id").asLong()));
        assertThat(page.path("total").asInt()).isEqualTo(ids.size());
        return ids;
    }
}
