package com.freeplm.bom;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.excel.Xlsx;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 單階 BOM 的 Excel 匯入與多階匯出。 */
class BomImportTest extends BomFixture {

    private static final List<String> HEADER = List.of("項次*", "類型", "料號*", "用量*", "位號", "備註");

    private static byte[] file(List<?>... rows) {
        List<List<?>> all = new ArrayList<>(List.of(HEADER));
        all.addAll(List.of(rows));
        return Xlsx.of(all);
    }

    private static List<Object> row(Object... cells) {
        return Arrays.asList(cells);
    }

    private Response preview(ApiClient by, long bom, byte[] file) {
        return by.upload("/api/boms/" + bom + "/import", "bom.xlsx", file);
    }

    private JsonNode previewed(long bom, byte[] file) {
        Response r = preview(engineer, bom, file);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return r.body();
    }

    private Response confirm(long bom, JsonNode preview) {
        return engineer.post("/api/boms/" + bom + "/import/" + preview.path("file").path("batchId").asLong() + "/confirm?version="
                + preview.path("version").asInt(), null);
    }

    private static List<String> list(JsonNode issues) {
        List<String> result = new ArrayList<>();
        issues.forEach(i -> result.add(i.path("row").asInt() + " " + i.path("field").asString() + " " + i.path("message").asString()));
        return result;
    }

    @Test
    void replacesLinesAndSubstitutes() {
        long kept = createPart(name());
        long removed = createPart(name());
        long added = createPart(name());
        long substitute = createPart(name());
        long second = createPart(name());
        long bom = bomOf(make(), List.of(line(10, kept, 1), line(20, removed, 2)));
        ok(act(engineer, bom, "checkout", null));
        JsonNode preview = previewed(bom, file(row(20, "主料", number(added), 3, "R1, R2", "新增的"),
                row(10, null, number(kept).toLowerCase(), 5, null, null), row(10, "替代料", number(substitute), 6),
                row(10, "替代料", number(second), 7)));
        assertThat(list(preview.path("file").path("errors"))).isEmpty();
        assertThat(list(preview.path("file").path("warnings"))).singleElement().asString().startsWith("2 位號");
        List<String> changes = new ArrayList<>();
        preview.path("comparison").path("items").forEach(i -> changes.add(i.path("change").asString()));
        assertThat(changes).containsExactlyInAnyOrder("CHANGED", "ADDED", "REMOVED");
        assertThat(bom(engineer, bom).path("content").path("lines").size()).as("預檢不修改").isEqualTo(2);

        ok(confirm(bom, preview));
        JsonNode lines = bom(engineer, bom).path("content").path("lines");
        assertThat(lines.size()).isEqualTo(2);
        assertThat(lines.path(0).path("partId").asLong()).isEqualTo(kept);
        assertThat(lines.path(0).path("quantity").asInt()).isEqualTo(5);
        assertThat(lines.path(0).path("substitutes").path(0).path("partId").asLong()).isEqualTo(substitute);
        assertThat(lines.path(0).path("substitutes").path(1).path("partId").asLong()).isEqualTo(second);
        assertThat(lines.path(1).path("remark").asString()).isEqualTo("新增的");
        assertThat(bom(admin, bom).path("content").path("lines").path(0).path("quantity").asInt()).as("入庫前他人看不到").isEqualTo(1);
        ok(act(engineer, bom, "checkin", Map.of()));
        assertThat(bom(admin, bom).path("content").path("lines").path(0).path("quantity").asInt()).isEqualTo(5);
    }

    @Test
    void listsEveryError() {
        long product = product(engineer);
        long parent = make();
        long child = make();
        long grandchild = make();
        long bom = bomOf(parent, List.of());
        bomOf(child, lines(parent));
        bomOf(grandchild, lines(parent));
        long dedicated = createPart(dedicatedBody(name(), product));
        String good = number(createPart(name()));
        String other = number(createPart(name()));
        ok(act(engineer, bom, "checkout", null));
        JsonNode preview = previewed(bom, file(
                row(10, null, number(child), 1), row(20, null, number(grandchild), 1), row(30, null, number(dedicated), 1),
                row(40, null, "NOPE", 1), row(40, "替代料", number(dedicated), 1), row(50, null, good, "很多"),
                row(50, null, good, 0), row(60, "替代料", other, 1), row(70, null, other, 1.5, null, null),
                row(70, "替代料", other, 1, "R1"), row("x", "其他", number(parent), 1)));
        List<String> errors = list(preview.path("file").path("errors"));
        assertThat(errors).anyMatch(e -> e.startsWith("2 料號 會形成循環")).anyMatch(e -> e.startsWith("3 料號 會形成循環"))
                .anyMatch(e -> e.startsWith("4 料號")).anyMatch(e -> e.startsWith("5 料號 沒有料號"))
                .anyMatch(e -> e.startsWith("6 料號")).anyMatch(e -> e.startsWith("7 用量"))
                .anyMatch(e -> e.startsWith("8 項次")).anyMatch(e -> e.startsWith("8 料號")).anyMatch(e -> e.startsWith("8 用量"))
                .anyMatch(e -> e.startsWith("9 項次 檔案中沒有")).anyMatch(e -> e.startsWith("10 用量"))
                .anyMatch(e -> e.startsWith("11 料號 替代料不能與主料相同")).anyMatch(e -> e.startsWith("11 位號"))
                .anyMatch(e -> e.startsWith("12 類型")).anyMatch(e -> e.startsWith("12 項次")).anyMatch(e -> e.startsWith("12 料號 會形成循環"));
        assertThat(preview.path("comparison").isNull()).isTrue();
        assertThat(confirm(bom, preview).code()).isEqualTo("import_invalid");
    }

    @Test
    void onlyIntoOwnCheckedOutDraft() {
        long bom = bomOf(make(), lines(createPart(name())));
        byte[] file = file(row(10, null, number(createPart(name())), 1));
        assertThat(preview(engineer, bom, file).code()).as("在庫").isEqualTo("not_checked_out");
        ApiClient other = loginAs("RD_ENGINEER");
        ok(act(other, bom, "checkout", null));
        assertThat(preview(engineer, bom, file).status()).as("他人出庫").isEqualTo(409);
        ok(act(other, bom, "cancel", null));
        ok(act(engineer, bom, "checkout", null));
        JsonNode preview = previewed(bom, file);
        ok(act(engineer, bom, "cancel", null));
        assertThat(confirm(bom, preview).code()).as("確認前已取消出庫").isEqualTo("not_checked_out");
        releaseBom(bom, JAN);
        assertThat(preview(engineer, bom, file).body().path("detail").asString()).as("已發行").contains("已發行");
    }

    @Test
    void changedDataRejectsWholeFile() {
        long bom = bomOf(make(), lines(createPart(name())));
        long good = createPart(name());
        long obsolete = createPart(name());
        ok(act(engineer, bom, "checkout", null));
        JsonNode preview = previewed(bom, file(row(10, null, number(good), 1), row(20, null, number(obsolete), 1)));
        JsonNode before = bom(engineer, bom).path("content");
        obsolete(obsolete, JAN);
        Response r = confirm(bom, preview);
        assertThat(r.code()).isEqualTo("data_changed");
        assertThat(r.body().path("detail").asString()).contains("第 3 列");
        assertThat(bom(engineer, bom).path("content")).isEqualTo(before);

        JsonNode stale = previewed(bom, file(row(10, null, number(good), 1)));
        ok(saveBom(engineer, bom, bomBody(lines(createPart(name())))));
        assertThat(confirm(bom, stale).code()).as("預檢後又編輯").isEqualTo("stale_version");
    }

    @Test
    void exportsStructure() {
        long leaf = createPart(name());
        long substitute = createPart(name());
        long middle = make();
        long top = make();
        bomOf(middle, List.of(with(line(10, leaf, 3), "substitutes", List.of(substitute(substitute, 4)))));
        bomOf(top, List.of(line(10, middle, 2)));
        assertThat(Xlsx.read(engineer.get("/api/boms/import/template").raw().getContentAsByteArray(), 0).get(0))
                .startsWith(HEADER.toArray(String[]::new));

        List<List<String>> working = Xlsx.read(engineer.get("/api/parts/" + top + "/structure/export?working=true").raw()
                .getContentAsByteArray(), 0);
        assertThat(working).anySatisfy(r -> assertThat(r.get(0)).startsWith("展開模式：工作版"))
                .anySatisfy(r -> assertThat(r.get(0)).startsWith("匯出時間："));
        assertThat(working.get(working.size() - 1)).startsWith("2.0", "10.0", number(leaf)).contains("A.1（未發行）", "3.0", "6.0")
                .anyMatch(c -> c.contains(number(substitute) + " × 4"));
        List<List<String>> dated = Xlsx.read(engineer.get("/api/parts/" + top + "/structure/export?date=2026-02-01").raw()
                .getContentAsByteArray(), 0);
        assertThat(dated).anySatisfy(r -> assertThat(r.get(0)).isEqualTo("展開日期：2026-02-01"));
    }
}
