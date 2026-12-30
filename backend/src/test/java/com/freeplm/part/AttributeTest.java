package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.common.BusinessDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 4.6、4.7 自訂屬性。 */
class AttributeTest extends PartFixture {

    @Autowired
    VersionService versions;

    /** 屬性會影響其他測試的零件，因此測試後停用。 */
    @AfterEach
    void deactivate() {
        jdbc.sql("UPDATE custom_attribute SET is_active = false").update();
    }

    private Map<String, Object> definition(String target, String label, String type, String... options) {
        return new HashMap<>(Map.of("target", target, "label", label, "dataType", type, "options", List.of(options),
                "required", false, "categoryIds", List.of(), "active", true, "version", 1));
    }

    private long attribute(Map<String, Object> body) {
        return created(admin.post("/api/settings/attributes", body)).path("id").asLong();
    }

    private ApiClient.Response change(long id, Map<String, Object> body) {
        Map<String, Object> b = new HashMap<>(body);
        b.put("version", definitionNode(body.get("target").toString(), id).path("version").asInt());
        return admin.put("/api/settings/attributes/" + id, b);
    }

    private JsonNode definitionNode(String target, long id) {
        return admin.get("/api/settings/attributes?target=" + target).body().path("attributes").valueStream()
                .filter(a -> a.path("id").asLong() == id).findFirst().orElseThrow();
    }

    private ApiClient.Response remove(String target, long id) {
        return delete(admin, "/api/settings/attributes/" + id + "?version=" + definitionNode(target, id).path("version").asInt());
    }

    private List<String> fields(String target, Long category) {
        return engineer.get("/api/attributes?target=" + target + (category == null ? "" : "&categoryId=" + category)).body()
                .findValuesAsString("id");
    }

    private Map<String, Object> withValues(String name, Map<Long, String> values) {
        Map<String, Object> body = partBody(name);
        body.put("attributes", values);
        return body;
    }

    private JsonNode values(long partId) {
        return detail(partId).path("revisions").get(0).path("attributes");
    }

    // ---- 定義 ----

    @ParameterizedTest
    @CsvSource({"PART, 名稱", "BOM, 基準 數量", "BOM_LINE, 用量", "DOCUMENT, 文件編號"})
    void everyTargetHasItsOwnAttributes(String target, String builtin) {
        String label = unique("屬性");
        long id = attribute(definition(target, label, "TEXT"));
        assertThat(fields(target, null)).contains("" + id);
        assertThat(admin.post("/api/settings/attributes", definition(target, " " + label + " ", "DATE")).code())
                .isEqualTo("duplicate_label");
        var rejected = admin.post("/api/settings/attributes", definition(target, builtin, "TEXT"));
        assertThat(rejected.code()).isEqualTo("duplicate_label");
        assertThat(rejected.body().path("detail").asString()).contains("已有名稱");
        for (String other : List.of("PART", "BOM", "BOM_LINE", "DOCUMENT")) {
            if (!other.equals(target)) {
                assertThat(fields(other, null)).doesNotContain("" + id);
                attribute(definition(other, label, "TEXT"));
            }
        }
        assertThat(remove(target, id).status()).isEqualTo(204);
    }

    @Test
    void onlyPartAttributesHaveCategories() {
        Map<String, Object> body = definition("BOM", unique("屬性"), "TEXT");
        body.put("categoryIds", List.of(categoryId));
        assertThat(admin.post("/api/settings/attributes", body).code()).isEqualTo("category_not_allowed");
        body = definition("PART", unique("屬性"), "TEXT");
        body.put("categoryIds", List.of(categoryId, 0));
        assertThat(admin.post("/api/settings/attributes", body).code()).isEqualTo("category_not_found");
        assertThat(admin.post("/api/settings/attributes", definition("PART", unique("屬性"), "SELECT", " ")).code())
                .isEqualTo("options_required");
    }

    @Test
    void categoryLimitIncludesDescendants() {
        long child = category(categoryId, unique("D"));
        long other = category(null, unique("E"));
        Map<String, Object> body = definition("PART", unique("屬性"), "TEXT");
        body.put("categoryIds", List.of(categoryId));
        String id = "" + attribute(body);
        assertThat(fields("PART", categoryId)).contains(id);
        assertThat(fields("PART", child)).contains(id);
        assertThat(fields("PART", other)).doesNotContain(id);
        assertThat(delete(admin, "/api/settings/part-categories/" + categoryId + "?version=1").code()).isEqualTo("in_use");
        assertThat(admin.put("/api/settings/part-categories/" + categoryId,
                Map.of("code", unique("Z"), "name", "x", "active", true, "version", 1)).code())
                .as("屬性使用中的分類不能改代碼").isEqualTo("category_in_use");
    }

    @Test
    void usedAttributeCanOnlyBeDeactivated() {
        String label = unique("屬性");
        Map<String, Object> select = definition("PART", label, "SELECT", "鋁", "鋼", "銅");
        long id = attribute(select);
        String name = name();
        long part = createPart(withValues(name, Map.of(id, "鋁")));
        assertThat(definitionNode("PART", id).path("inUse").asBoolean()).isTrue();
        assertThat(remove("PART", id).code()).isEqualTo("attribute_in_use");
        assertThat(change(id, definition("PART", label, "TEXT")).code()).isEqualTo("attribute_in_use");
        var lost = change(id, definition("PART", label, "SELECT", "鋼"));
        assertThat(lost.code()).isEqualTo("option_in_use");
        assertThat(lost.body().path("detail").asString()).contains("鋁").doesNotContain("銅");
        assertThat(change(id, definition("PART", label, "SELECT", "鋼", "鋁")).status()).as("未使用的選項可以移除").isEqualTo(200);

        // 停用後不能再編輯，但既有內容保留並可查看
        select = definition("PART", label, "SELECT", "鋼", "鋁");
        select.put("active", false);
        assertThat(change(id, select).status()).isEqualTo(200);
        assertThat(fields("PART", categoryId)).doesNotContain("" + id);
        assertThat(update(engineer, part, withValues(name, Map.of(id, "鋼"))).code()).isEqualTo("invalid_attribute");
        assertThat(update(engineer, part, withValues(name, Map.of())).status()).isEqualTo(200);
        assertThat(values(part).path("" + id).asString()).isEqualTo("鋁");
        JsonNode field = detail(part).path("attributes").valueStream().filter(f -> f.path("id").asLong() == id).findFirst().orElseThrow();
        assertThat(field.path("editable").asBoolean()).isFalse();
    }

    @Test
    void unusedAttributeCanChangeType() {
        String label = unique("屬性");
        long id = attribute(definition("PART", label, "SELECT", "a"));
        var changed = change(id, definition("PART", label, "NUMBER"));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("options").size()).isZero();
        assertThat(remove("PART", id).status()).isEqualTo(204);
        assertThat(admin.get("/api/audit-logs?subjectType=CUSTOM_ATTRIBUTE&subjectId=" + id).body().path("items")
                .findValuesAsString("action")).containsExactly("DELETE", "UPDATE", "CREATE");
    }

    @Test
    void orderCanBeChanged() {
        long a = attribute(definition("DOCUMENT", unique("屬性"), "TEXT"));
        long b = attribute(definition("DOCUMENT", unique("屬性"), "TEXT"));
        List<Long> ids = new ArrayList<>(admin.get("/api/settings/attributes?target=DOCUMENT").body().path("attributes")
                .findValuesAsString("id").stream().map(Long::valueOf).toList());
        Collections.swap(ids, ids.indexOf(a), ids.indexOf(b));
        assertThat(admin.put("/api/settings/attributes/order", Map.of("target", "DOCUMENT", "ids", ids)).status()).isEqualTo(200);
        List<String> shown = fields("DOCUMENT", null);
        assertThat(shown.indexOf("" + b)).isLessThan(shown.indexOf("" + a));
        assertThat(admin.put("/api/settings/attributes/order", Map.of("target", "DOCUMENT", "ids", List.of(a))).code())
                .isEqualTo("stale_version");
    }

    // ---- 內容 ----

    @ParameterizedTest
    @CsvSource({"TEXT, 不鏽鋼, 不鏽鋼", "NUMBER, 3.250, 3.25", "NUMBER, -0.5, -0.5", "NUMBER, 1000, 1000",
            "NUMBER, 三, ", "NUMBER, 1234567890123456, ", "NUMBER, 1e99, ", "DATE, 2027-01-31, 2027-01-31",
            "DATE, 2027-02-30, ", "DATE, 01/31, ", "SELECT, 紅, 紅", "SELECT, 藍, "})
    void valuesFollowType(String type, String input, String expected) {
        long id = attribute(definition("PART", unique("屬性"), type, "紅", "綠"));
        var r = engineer.post("/api/parts", withValues(name(), Map.of(id, input)));
        if (expected == null) {
            assertThat(r.code()).isEqualTo("invalid_attribute");
            assertThat(r.body().path("errors").get(0).path("field").asString()).isEqualTo("attributes." + id);
        } else {
            JsonNode value = created(r).path("revisions").get(0).path("attributes").path("" + id);
            assertThat(value.asString()).isEqualTo(expected);
            assertThat(value.isNumber()).isEqualTo(type.equals("NUMBER"));
        }
    }

    @Test
    void valuesBelongToRevision() {
        String label = unique("屬性");
        long id = attribute(definition("PART", label, "TEXT"));
        long part = createPart(withValues(name(), Map.of(id, "鋁")));
        release(part, BusinessDate.today());
        String name = name();
        addRevision(part, "B", 2, name);
        assertThat(update(engineer, part, withValues(name, Map.of(id, "鋼"))).status()).isEqualTo(200);
        JsonNode revisions = detail(part).path("revisions");
        assertThat(revisions.get(0).path("attributes").path("" + id).asString()).isEqualTo("鋼");
        assertThat(revisions.get(1).path("attributes").path("" + id).asString()).isEqualTo("鋁");
        JsonNode log = admin.get("/api/audit-logs/subjects/PART/" + part).body().path("items").get(0);
        assertThat(log.path("beforeData").path("attributes").path(label).asString()).isEqualTo("鋁");
        assertThat(log.path("afterData").path("attributes").path(label).asString()).isEqualTo("鋼");

        assertThat(update(engineer, part, withValues(name, Map.of(id, " "))).status()).isEqualTo(200);
        assertThat(values(part).has("" + id)).as("空白代表清除").isFalse();
        assertThat(remove("PART", id).code()).as("舊版仍有內容").isEqualTo("attribute_in_use");
    }

    @Test
    void requiredAttributeBlocksSubmitOnly() {
        long part = createPart(name());
        String label = unique("屬性");
        Map<String, Object> body = definition("PART", label, "NUMBER");
        body.put("required", true);
        body.put("categoryIds", List.of(categoryId));
        long id = attribute(body);
        String name = name();
        assertThat(update(engineer, part, partBody(name)).status()).as("未填寫仍可儲存").isEqualTo(200);
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(part), true)).extracting(FieldError::message)
                .containsExactly(number(part) + " 未填寫「" + label + "」");
        assertThat(update(engineer, part, withValues(name, Map.of(id, "0"))).status()).isEqualTo(200);
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(part), true)).isEmpty();

        // 縮小適用分類後不再要求，既有內容保留
        long unfilled = createPart(name());
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(unfilled), true)).hasSize(1);
        body.put("categoryIds", List.of(category(null, unique("D"))));
        assertThat(change(id, body).status()).isEqualTo(200);
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(unfilled), true)).isEmpty();
        assertThat(values(part).path("" + id).asInt(-1)).isZero();
        assertThat(detail(unfilled).path("attributes").findValuesAsString("id")).doesNotContain("" + id);
        assertThat(detail(part).path("attributes").findValuesAsString("id")).contains("" + id);
    }
}
