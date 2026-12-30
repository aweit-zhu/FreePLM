package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.excel.Xlsx;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 零件的 Excel 匯入與匯出。 */
class PartImportTest extends PartFixture {

    @Autowired
    private DuplicateService duplicates;

    private static final List<String> HEADER = List.of("料號", "名稱*", "規格", "分類代碼*", "單位代碼*", "來源*", "歸屬*", "適用產品代碼");

    private String uomCode() {
        return jdbc.sql("SELECT code FROM uom WHERE id = ?").param(uomId).query(String.class).single();
    }

    private String productCode(long id) {
        return jdbc.sql("SELECT code FROM product WHERE id = ?").param(id).query(String.class).single();
    }

    private List<Object> row(Object number, String name, Object... changes) {
        List<Object> row = new ArrayList<>(Arrays.asList(number, name, "", categoryCode, uomCode(), "外購", "共用", null));
        for (int i = 0; i < changes.length; i += 2) {
            row.set((Integer) changes[i], changes[i + 1]);
        }
        return row;
    }

    @SafeVarargs
    private static byte[] file(List<Object>... rows) {
        List<List<?>> all = new ArrayList<>(List.of(HEADER));
        all.addAll(List.of(rows));
        return Xlsx.of(all);
    }

    private Response preview(byte[] file) {
        return engineer.upload("/api/parts/import", "零件.xlsx", file);
    }

    private JsonNode previewed(byte[] file) {
        Response r = preview(file);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return r.body();
    }

    private Response confirm(ApiClient by, JsonNode preview) {
        return by.post("/api/parts/import/" + preview.path("batchId").asLong() + "/confirm", null);
    }

    private static List<String> list(JsonNode issues) {
        List<String> result = new ArrayList<>();
        issues.forEach(i -> result.add(i.path("row").asInt() + " " + i.path("field").asString() + " " + i.path("message").asString()));
        return result;
    }

    private int parts() {
        return jdbc.sql("SELECT count(*) FROM part").query(Integer.class).single();
    }

    @Test
    void templateMarksRequiredColumns() {
        Response r = engineer.get("/api/parts/import/template");
        assertThat(r.status()).isEqualTo(200);
        byte[] file = r.raw().getContentAsByteArray();
        assertThat(Xlsx.read(file, 0).get(0)).startsWith(HEADER.toArray(String[]::new));
        assertThat(Xlsx.read(file, 1)).anySatisfy(row -> assertThat(row).startsWith("名稱", "是").contains("貼片電阻"));
        assertThat(Xlsx.read(file, 2)).anySatisfy(row -> assertThat(row).startsWith(categoryCode));
        assertThat(previewed(file).path("errors").size()).as("沒有填寫資料").isEqualTo(1);
    }

    @Test
    void importsDraftsInStock() {
        long product = product(engineer);
        String number = unique("IMP-");
        JsonNode preview = previewed(file(row(number.toLowerCase(), name(), 2, "規格 A", 5, "自製"),
                row(null, name(), 6, "產品專用", 7, productCode(product)), row(null, name())));
        assertThat(list(preview.path("errors"))).isEmpty();
        assertThat(preview.path("total").asInt()).isEqualTo(3);
        assertThat(preview.path("valid").asInt()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT count(*) FROM part WHERE part_number = ?").param(number).query(Integer.class).single())
                .as("預檢不寫入").isZero();

        assertThat(confirm(loginAs("RD_ENGINEER"), preview).status()).as("只能確認自己的預檢").isEqualTo(404);
        assertThat(confirm(engineer, preview).body().path("count").asInt()).isEqualTo(3);
        assertThat(confirm(engineer, preview).code()).isEqualTo("already_imported");

        long id = jdbc.sql("SELECT id FROM part WHERE part_number = ?").param(number).query(Long.class).single();
        JsonNode part = detail(id);
        JsonNode revision = part.path("revisions").path(0);
        assertThat(revision.path("rev").asString() + "." + revision.path("iterationNo").asInt()).isEqualTo("A.1");
        assertThat(revision.path("state").asString()).isEqualTo("DRAFT");
        assertThat(revision.path("source").asString()).isEqualTo("MAKE");
        assertThat(part.path("checkout").path("userId").isNull()).as("在庫").isTrue();
        assertThat(engineer.get("/api/parts?scope=DEDICATED&productId=" + product).body().path("total").asInt()).isEqualTo(1);
        assertThat(engineer.get("/api/audit-logs/subjects/PART/" + id).body().toString()).contains("CREATE");
        assertThat(engineer.get("/api/search?q=" + number).body().path("total").asInt()).as("可以搜尋").isEqualTo(1);
    }

    @Test
    void listsEveryErrorWithoutWriting() {
        String taken = number(createPart(name()));
        String same = unique("SAME-");
        int before = parts();
        JsonNode preview = previewed(file(row(taken, name()), row(same, name()), row(same.toLowerCase(), name()),
                row("不合法", null, 3, "NOPE", 4, "NOPE", 5, "買的", 6, "都可以"), row(null, "長".repeat(201)),
                row(null, name(), 6, "產品專用"), row(null, name(), 6, "產品專用", 7, "NOPE"), row(null, name())));
        List<String> errors = list(preview.path("errors"));
        assertThat(errors).anyMatch(e -> e.startsWith("2 料號") && e.contains("已被使用"))
                .anyMatch(e -> e.startsWith("4 料號 與第 3 列"))
                .anyMatch(e -> e.startsWith("5 名稱 必須填寫")).anyMatch(e -> e.startsWith("5 料號"))
                .anyMatch(e -> e.startsWith("5 分類代碼")).anyMatch(e -> e.startsWith("5 單位代碼"))
                .anyMatch(e -> e.startsWith("5 來源")).anyMatch(e -> e.startsWith("5 歸屬"))
                .anyMatch(e -> e.startsWith("6 名稱")).anyMatch(e -> e.startsWith("7 適用產品代碼"))
                .anyMatch(e -> e.startsWith("8 適用產品代碼 沒有代碼為「NOPE」"));
        assertThat(errors).noneMatch(e -> e.startsWith("3 ") || e.startsWith("9 "));
        assertThat(preview.path("valid").asInt()).isEqualTo(2);
        assertThat(confirm(engineer, preview).code()).isEqualTo("import_invalid");
        assertThat(parts()).isEqualTo(before);
    }

    @Test
    void findsDuplicates() {
        String key = name();
        Map<String, Object> body = partBody("降壓電源模組" + key);
        body.put("specification", "12V 轉 5V");
        String existing = number(createPart(body));
        String twice = name();
        JsonNode preview = previewed(file(row(null, "降壓 電源模組" + key.toUpperCase(), 2, "12v轉5V"),
                row(null, "降壓電源模組" + key + "X", 2, "24V 轉 3V"), row(null, twice), row(null, twice)));
        assertThat(list(preview.path("errors"))).hasSize(2).anyMatch(e -> e.startsWith("2 名稱") && e.contains(existing))
                .anyMatch(e -> e.startsWith("5 名稱 與 第 4 列"));
        assertThat(list(preview.path("warnings"))).singleElement().asString().startsWith("3 名稱").contains(existing);

        JsonNode similar = previewed(file(row(null, "降壓電源模組" + key + "X", 2, "24V 轉 3V")));
        assertThat(similar.path("warnings").size()).isEqualTo(1);
        assertThat(confirm(engineer, similar).status()).as("只有提醒時可以匯入").isEqualTo(200);
    }

    /** 整批比對的結果須與建立零件時的單筆查詢相同。 */
    @Test
    void ranksSimilarPartsLikeSingleCheck() {
        String key = name();
        List<String> names = List.of("厚膜電阻 " + key, "厚膜電阻" + key + " 精密", "Thick film " + key, key + " ＡＢＣ-12 é 電阻");
        for (int i = 0; i < 12; i++) {
            Map<String, Object> body = partBody(names.get(i % 4));
            body.put("specification", i % 5 == 0 ? "" : "0603 1% " + key + " " + i * 7 + "K");
            createPart(body);
        }
        List<DuplicateMapper.ImportRow> rows = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            rows.add(new DuplicateMapper.ImportRow(i, categoryId, names.get(i % 4) + (i < 4 ? "" : " 改"), i == 7 ? "" : "0603 " + key + " " + i * 14 + "K"));
        }
        for (DuplicateMapper.ImportRow row : rows) {
            List<String> single = duplicates.find(new DuplicateService.Content(null, categoryId, row.name(), row.specification()))
                    .stream().limit(3).map(DuplicateMapper.Match::partNumber).toList();
            assertThat(duplicates.findForImport(rows, true).stream().filter(m -> m.row() == row.row()).map(DuplicateMapper.ImportMatch::other).toList())
                    .as(row.toString()).hasSize(3).isEqualTo(single);
        }
    }

    @Test
    void followsTeamAndPermission() {
        long other = product(loginAs("RD_ENGINEER"));
        assertThat(list(previewed(file(row(null, name(), 6, "產品專用", 7, productCode(other)))).path("errors")))
                .singleElement().asString().startsWith("2 適用產品代碼").contains("團隊");
        assertThat(loginAs("QA").upload("/api/parts/import", "a.xlsx", file(row(null, name()))).status()).isEqualTo(403);
    }

    @Test
    void changedDataRejectsWholeFile() {
        String number = unique("RACE-");
        String good = unique("GOOD-");
        JsonNode preview = previewed(file(row(good, name()), row(number, name())));
        Map<String, Object> body = partBody(name());
        body.put("partNumber", number);
        createPart(body);
        Response r = confirm(engineer, preview);
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.code()).isEqualTo("data_changed");
        assertThat(r.body().path("detail").asString()).contains("第 3 列").contains(number);
        assertThat(jdbc.sql("SELECT count(*) FROM part WHERE part_number = ?").param(good).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT status FROM import_batch WHERE id = ?").param(preview.path("batchId").asLong())
                .query(String.class).single()).isEqualTo("VALID");
    }

    @Test
    void importsAttributes() {
        String label = unique("額定電壓");
        long id = created(admin.post("/api/settings/attributes", Map.of("target", "PART", "label", label, "dataType", "NUMBER",
                "options", List.of(), "required", false, "categoryIds", List.of(categoryId)))).path("id").asLong();
        List<Object> header = new ArrayList<>(HEADER);
        header.add("屬性：" + label);
        header.add("自己加的欄位");
        List<Object> good = row(null, name());
        good.addAll(List.of(12.5, "備忘"));
        List<Object> bad = row(null, name());
        bad.add("很高");
        JsonNode preview = previewed(Xlsx.of(List.of(header, good, bad)));
        assertThat(list(preview.path("errors"))).singleElement().asString().startsWith("3 屬性：" + label);
        assertThat(list(preview.path("warnings"))).singleElement().asString().startsWith("1 自己加的欄位");
        assertThat(confirm(engineer, previewed(Xlsx.of(List.of(header, good)))).status()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT attributes ->> ? FROM part_revision WHERE name = ?").params(Long.toString(id), good.get(1))
                .query(String.class).single()).isEqualTo("12.5");
        assertThat(delete(admin, "/api/settings/attributes/" + id + "?version=1").status()).isEqualTo(409);
        jdbc.sql("UPDATE custom_attribute SET is_active = false WHERE id = ?").param(id).update();
    }

    @Test
    void rejectsUnreadableAndLargeFiles() {
        assertThat(engineer.upload("/api/parts/import", "a.csv", new byte[] {1}).code()).isEqualTo("unsupported_type");
        assertThat(preview("不是 Excel".getBytes()).code()).isEqualTo("unreadable_file");
        JsonNode missing = previewed(Xlsx.of(List.of(List.of("料號", "名稱"), List.of("A", "B"))));
        assertThat(list(missing.path("errors"))).anyMatch(e -> e.startsWith("1 分類代碼 缺少這個欄位"));

        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5001; i++) {
            rows.add(row(null, name()));
        }
        assertThat(preview(file(rows.toArray(List[]::new))).code()).isEqualTo("too_many_rows");
    }

    @Test
    void importsFiveThousandRows() {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            rows.add(row(null, name(), 2, name()));
        }
        byte[] file = file(rows.toArray(List[]::new));
        long start = System.nanoTime();
        JsonNode preview = previewed(file);
        long checked = System.nanoTime();
        assertThat(preview.path("valid").asInt()).isEqualTo(5000);
        assertThat(confirm(engineer, preview).body().path("count").asInt()).isEqualTo(5000);
        long imported = System.nanoTime();
        System.out.printf("5,000 列：預檢 %d ms，匯入 %d ms%n", (checked - start) / 1_000_000, (imported - checked) / 1_000_000);
        assertThat((imported - start) / 1_000_000_000).as("秒").isLessThan(30);
    }

    /** 自動編號須避開檔案中指定的料號，並接續之後由畫面建立的零件。 */
    @Test
    void assignsNumbersAroundGivenOnes() {
        String given = categoryCode + "-000002";
        List<String> names = List.of(name(), name(), name());
        JsonNode preview = previewed(file(row(null, names.get(0)), row(given, names.get(1)), row(null, names.get(2))));
        assertThat(confirm(engineer, preview).status()).isEqualTo(200);
        assertThat(names.stream().map(n -> jdbc.sql("SELECT part_number FROM part JOIN part_revision r ON r.part_id = part.id "
                + "WHERE r.name = ?").param(n).query(String.class).single()).toList())
                .containsExactly(categoryCode + "-000001", given, categoryCode + "-000003");
        assertThat(number(createPart(name()))).isEqualTo(categoryCode + "-000004");
    }

    /** 匯入與畫面建立的零件，內容、版本歷程與稽核紀錄應相同。 */
    @Test
    void writesTheSameAsCreating() {
        long product = product(engineer);
        String name = name();
        Map<String, Object> body = dedicatedBody(name + " 一", product);
        body.put("specification", "10K");
        long created = createPart(body);
        assertThat(confirm(engineer, previewed(file(row(null, name() + " 二", 2, "10K", 6, "產品專用", 7, productCode(product))))).status())
                .isEqualTo(200);
        long imported = jdbc.sql("SELECT max(id) FROM part WHERE category_id = ?").param(categoryId).query(Long.class).single();
        String snapshot = "SELECT i.snapshot - 'name' FROM revision_iteration i JOIN part_revision r ON r.id = i.part_revision_id "
                + "WHERE r.part_id = ?";
        assertThat(jdbc.sql(snapshot).param(imported).query(String.class).single())
                .isEqualTo(jdbc.sql(snapshot).param(created).query(String.class).single());
        String log = "SELECT after_data - 'name' - 'partNumber' FROM audit_log WHERE subject_type = 'PART' AND action = 'CREATE' "
                + "AND subject_id = ?";
        assertThat(jdbc.sql(log).param(imported).query(String.class).single())
                .isEqualTo(jdbc.sql(log).param(created).query(String.class).single());
    }

    @Test
    void exportsTheFilteredList() {
        String name = name();
        Map<String, Object> body = partBody("=1+1 " + name);
        body.put("specification", "=HYPERLINK(\"http://example.com\")");
        String number = number(createPart(body));
        createPart(name());
        Response r = loginAs("QA").get("/api/parts/export?keyword=" + name);
        assertThat(r.raw().getHeader("Content-Disposition")).contains("attachment");
        List<List<String>> rows = Xlsx.read(r.raw().getContentAsByteArray(), 0);
        assertThat(rows).anySatisfy(row -> assertThat(row.get(0)).startsWith("匯出時間："));
        assertThat(rows.get(rows.size() - 1)).startsWith(number, "=1+1 " + name, "=HYPERLINK(\"http://example.com\")")
                .contains("草稿", "A.1", "共用").doesNotContain("公式");
        assertThat(rows).filteredOn(row -> row.contains("草稿")).hasSize(1);

        Response found = engineer.post("/api/search/advanced/export", Map.of("type", "PART", "match", "ALL", "rules",
                List.of(Map.of("field", "name", "operator", "CONTAINS", "value", name)), "includeOld", false, "columns",
                List.of("state", "source"), "descending", false));
        List<List<String>> advanced = Xlsx.read(found.raw().getContentAsByteArray(), 0);
        assertThat(advanced.get(advanced.size() - 1)).containsExactly(number, "=1+1 " + name, "A.1", "草稿", "外購");
    }
}
