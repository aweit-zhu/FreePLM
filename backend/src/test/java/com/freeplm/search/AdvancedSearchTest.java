package com.freeplm.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.common.BusinessDate;
import com.freeplm.form.FormFixture;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** 進階搜尋的條件組合，以及儲存與分享。 */
class AdvancedSearchTest extends FormFixture {

    private static final LocalDate TODAY = BusinessDate.today();

    private static Map<String, Object> rule(String field, String operator, Object value) {
        Map<String, Object> rule = new HashMap<>(Map.of("field", field, "operator", operator));
        rule.put("value", value == null ? null : value.toString());
        return rule;
    }

    @SafeVarargs
    private static Map<String, Object> query(String type, String match, Map<String, Object>... rules) {
        return new HashMap<>(Map.of("type", type, "match", match, "rules", List.of(rules), "includeOld", false,
                "descending", false));
    }

    private static Response run(ApiClient by, Map<String, Object> query) {
        return by.post("/api/search/advanced?size=100", query);
    }

    private static List<Long> ids(Response r) {
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        assertThat(r.body().path("total").asInt()).isEqualTo(r.body().path("items").size());
        return r.body().path("items").valueStream().map(i -> i.path("id").asLong()).toList();
    }

    /** 這個測試建立的零件都在自己的分類，不受其他測試影響。 */
    @SafeVarargs
    private List<Long> parts(Map<String, Object>... rules) {
        Map<String, Object> query = query("PART", "ALL");
        List<Map<String, Object>> all = new ArrayList<>(List.of(rules));
        all.add(rule("category", "EQ", categoryId));
        query.put("rules", all);
        return ids(run(engineer, query));
    }

    private Map<String, Object> partWith(String name, String source, String specification) {
        Map<String, Object> body = partBody(name);
        body.put("source", source);
        body.put("specification", specification);
        return body;
    }

    private void checkout(ApiClient by, long part, int daysAgo) {
        assertThat(by.post("/api/versions/PART/" + revisionId(part) + "/checkout", null).status()).isEqualTo(204);
        jdbc.sql("UPDATE checkout SET checked_out_at = now() - make_interval(days => ?) WHERE part_revision_id = ?")
                .params(daysAgo, revisionId(part)).update();
    }

    // ---- 條件 ----

    @Test
    void combinesWithAllOrAny() {
        String key = name();
        long a = createPart(partWith("甲" + key, "BUY", "10K 0603"));
        long b = createPart(partWith(name(), "MAKE", "22K 0603"));
        long c = createPart(partWith(name(), "MAKE", key + " 0805"));
        assertThat(parts(rule("specification", "CONTAINS", "０６０３"), rule("source", "EQ", "MAKE"))).containsExactly(b);
        assertThat(ids(run(engineer, query("PART", "ANY", rule("name", "CONTAINS", key), rule("specification", "EQ", key + " 0805")))))
                .containsExactlyInAnyOrder(a, c);
        assertThat(parts()).containsExactlyInAnyOrder(a, b, c);
        assertThat(parts(rule("specification", "NOT_CONTAINS", "0603"))).containsExactly(c);
        assertThat(parts(rule("source", "NE", "MAKE"))).containsExactly(a);
    }

    @Test
    void categoryIncludesChildren() {
        long child = category(categoryId, unique("C"));
        Map<String, Object> body = partBody(name());
        body.put("categoryId", child);
        long part = createPart(body);
        long parent = createPart(name());
        assertThat(parts()).containsExactlyInAnyOrder(part, parent);
        assertThat(ids(run(engineer, query("PART", "ALL", rule("category", "EQ", child))))).containsExactly(part);
    }

    @Test
    void productAndEmptyConditions() {
        long own = createPart(dedicatedBody(name(), productId));
        long common = createPart(name());
        assertThat(parts(rule("product", "EQ", productId))).containsExactly(own);
        assertThat(parts(rule("product", "NE", productId))).containsExactly(common);
        assertThat(parts(rule("product", "EMPTY", null))).containsExactly(common);
        assertThat(parts(rule("product", "NOT_EMPTY", null))).containsExactly(own);
        assertThat(parts(rule("specification", "EMPTY", null))).containsExactlyInAnyOrder(own, common);
    }

    @Test
    void specialCharactersAreLiteral() {
        long part = createPart(partWith(name(), "BUY", "100%_'; DROP TABLE part; --"));
        createPart(partWith(name(), "BUY", "其他內容"));
        assertThat(parts(rule("specification", "CONTAINS", "%_'"))).containsExactly(part);
        assertThat(parts(rule("specification", "CONTAINS", "#{q.today}"))).isEmpty();
        assertThat(parts(rule("specification", "CONTAINS", "${q.where}"))).isEmpty();
    }

    @Test
    void customAttributesByType() {
        long number = attribute("耐壓", "NUMBER", List.of());
        long date = attribute("承認日", "DATE", List.of());
        long choice = attribute("封裝", "SELECT", List.of("0402", "0603"));
        long a = createPart(withAttributes(Map.of(number, "9.5", date, "2026-01-05", choice, "0402")));
        long b = createPart(withAttributes(Map.of(number, "100", date, "2026-03-01", choice, "0603")));
        long none = createPart(name());
        assertThat(parts(rule("a:" + number, "GT", "20"))).as("以數值比較，不是文字").containsExactly(b);
        assertThat(parts(rule("a:" + number, "LE", "9.5"))).containsExactly(a);
        assertThat(parts(rule("a:" + date, "GE", "2026-02-01"))).containsExactly(b);
        assertThat(parts(rule("a:" + choice, "EQ", "0402"))).containsExactly(a);
        assertThat(parts(rule("a:" + choice, "EMPTY", null))).containsExactly(none);

        Map<String, Object> sorted = query("PART", "ALL", rule("category", "EQ", categoryId));
        sorted.putAll(Map.of("sort", "a:" + number, "descending", true, "columns", List.of("a:" + number, "category", "source")));
        assertThat(ids(run(engineer, sorted))).as("空白排在最後").containsExactly(b, a, none);
        JsonNode values = run(engineer, sorted).body().path("items").get(0).path("values");
        assertThat(values.path("a:" + number).asString()).isEqualTo("100");
        assertThat(values.path("source").asString()).isEqualTo("外購");
        assertThat(values.path("category").asString()).contains(categoryCode);

        jdbc.sql("UPDATE custom_attribute SET is_active = false WHERE id = ?").param(number).update();
        Response removed = run(engineer, query("PART", "ALL", rule("a:" + number, "GT", "20")));
        assertThat(removed.status()).as("條件失效時不執行，避免查出過多資料").isEqualTo(422);
        assertThat(messages(removed).get(0)).contains("第 1 個條件", "不能搜尋");
    }

    private long attribute(String label, String type, List<String> options) {
        return created(admin.post("/api/settings/attributes", Map.of("target", "PART", "label", unique(label), "dataType", type,
                "options", options, "required", false, "categoryIds", Set.of(categoryId)))).path("id").asLong();
    }

    private Map<String, Object> withAttributes(Map<Long, String> values) {
        Map<String, Object> body = partBody(name());
        body.put("attributes", values);
        return body;
    }

    // ---- 版次 ----

    @Test
    void latestOnlyUnlessOldIncluded() {
        long part = createPart(name());
        release(part, TODAY.minusDays(30));
        addRevision(part, "B", 2, name());
        assertThat(parts(rule("state", "EQ", "DRAFT"))).containsExactly(part);
        assertThat(parts(rule("state", "EQ", "CURRENT"))).as("改版中仍有現行版次").containsExactly(part);
        release(part, TODAY.minusDays(1));
        assertThat(parts(rule("state", "EQ", "SUPERSEDED"))).isEmpty();
        assertThat(parts(rule("effectiveFrom", "WITHIN", 7))).containsExactly(part);
        assertThat(parts(rule("effectiveFrom", "OLDER", 7))).isEmpty();

        Map<String, Object> old = query("PART", "ALL", rule("category", "EQ", categoryId), rule("state", "EQ", "SUPERSEDED"));
        old.put("includeOld", true);
        assertThat(ids(run(engineer, old))).containsExactly(part);
        JsonNode found = run(engineer, old).body().path("items").get(0);
        assertThat(found.path("version").asString()).isEqualTo("A");
        assertThat(found.path("latest").asBoolean()).isFalse();
    }

    @Test
    void checkedOutChangesAreNotSearched() {
        long part = createPart(name());
        checkout(engineer, part, 0);
        assertThat(save(engineer, part, partWith(name(), "BUY", "尚未入庫")).status()).isEqualTo(200);
        assertThat(parts(rule("specification", "CONTAINS", "尚未入庫"))).isEmpty();
        assertThat(parts(rule("checkedOutBy", "NOT_EMPTY", null))).containsExactly(part);
    }

    // ---- 所有欄位與單據屬性 ----

    @Test
    void everyFieldOfEveryKindCanRun() {
        long type = publishedType(searchable("客戶名稱", "TEXT"), searchable("承辦人", "PERSON"), searchable("報告", "ATTACHMENT"),
                searchable("期限", "DATE"), searchable("相關 BOM", "BOM"), searchable("相關單據", "FORM"));
        createForm(type);
        for (String kind : List.of("PRODUCT", "PROJECT", "PART", "BOM", "DOCUMENT", "FORM", "SUPPLIER")) {
            tryFields(kind, null);
        }
        tryFields("FORM", type);
    }

    private void tryFields(String kind, Long formType) {
        JsonNode fields = engineer.get("/api/search/fields?type=" + kind + (formType == null ? "" : "&formTypeId=" + formType))
                .body().path("fields");
        assertThat(fields.size()).isGreaterThan(5);
        for (JsonNode f : fields) {
            String key = f.path("key").asString();
            List<Map<String, Object>> rules = switch (f.path("type").asString()) {
                case "TEXT" -> List.of(rule(key, "CONTAINS", "x"), rule(key, "NOT_CONTAINS", "x"), rule(key, "EQ", "x"));
                case "NUMBER" -> List.of(rule(key, "GT", "1"), rule(key, "LE", "1"), rule(key, "NE", "1"));
                case "DATE" -> List.of(rule(key, "EQ", "2026-01-01"), rule(key, "OLDER", "3"), rule(key, "WITHIN", "3"));
                default -> List.of(rule(key, "EQ", "1"), rule(key, "NE", "1"));
            };
            for (Map<String, Object> r : rules) {
                Map<String, Object> q = query(kind, "ANY", r, rule(key, "EMPTY", null), rule(key, "NOT_EMPTY", null));
                q.putAll(Map.of("columns", List.of(key), "sort", key));
                q.put("formTypeId", formType);
                Response found = run(engineer, q);
                assertThat(found.status()).as("%s %s %s", kind, r, found.body()).isEqualTo(200);
            }
        }
    }

    private static Map<String, Object> searchable(String label, String type) {
        Map<String, Object> f = field(label, type);
        f.put("searchable", true);
        return f;
    }

    @Test
    void searchableFormAttributeBecomesCondition() {
        long type = publishedType(searchable("客戶名稱", "TEXT"), field("內部備註", "TEXT"), searchable("承辦人", "PERSON"));
        String customer = "a:" + key(type, "客戶名稱");
        String person = "a:" + key(type, "承辦人");
        long a = formWith(type, Map.of(customer.substring(2), "大同公司", person.substring(2), String.valueOf(userId(lead))));
        long b = formWith(type, Map.of(customer.substring(2), "聲寶公司"));
        JsonNode options = engineer.get("/api/search/fields?type=FORM&formTypeId=" + type).body();
        assertThat(options.path("fields").valueStream().map(f -> f.path("label").asString()))
                .contains("客戶名稱", "承辦人").doesNotContain("內部備註");
        assertThat(options.path("formTypes").valueStream().map(f -> f.path("value").asString())).contains(String.valueOf(type));

        Map<String, Object> q = query("FORM", "ALL", rule(customer, "CONTAINS", "大同"));
        q.put("formTypeId", type);
        q.put("columns", List.of(person, "owner", "已移除的欄位"));
        assertThat(ids(run(engineer, q))).containsExactly(a);
        assertThat(run(engineer, q).body().path("items").get(0).path("values").size()).isEqualTo(2);
        q.put("rules", List.of());
        assertThat(ids(run(engineer, q))).as("只列出該類單據").containsExactlyInAnyOrder(a, b);
        q.remove("formTypeId");
        q.put("rules", List.of(rule(customer, "CONTAINS", "大同")));
        assertThat(run(engineer, q).status()).as("沒有指定類型時不能使用其屬性").isEqualTo(422);
    }

    private long formWith(long type, Map<String, String> attributes) {
        return created(create(engineer, type, attributes)).path("form").path("id").asLong();
    }

    @Test
    void builtinFormFieldsAreSearchable() {
        long ic = jdbc.sql("SELECT id FROM form_type WHERE code = 'IC'").query(Long.class).single();
        configure(ic, c -> searchable(c, true));
        try {
            String reason = name();
            long form = formWith(ic, Map.of("description", "原因" + reason, "planned_effective_date", "2099-01-31"));
            Map<String, Object> q = query("FORM", "ALL", rule("a:description", "CONTAINS", reason),
                    rule("a:planned_effective_date", "EQ", "2099-01-31"));
            q.put("formTypeId", ic);
            assertThat(ids(run(engineer, q))).containsExactly(form);
        } finally {
            configure(ic, c -> searchable(c, false));
        }
    }

    private static void searchable(Map<String, Object> config, boolean searchable) {
        items(config, "fields").replaceAll(f -> {
            Map<String, Object> field = new HashMap<>(f);
            if (Set.of("description", "planned_effective_date").contains(f.get("key"))) {
                field.put("searchable", searchable);
            }
            return field;
        });
    }

    @Test
    void rejectsInvalidConditions() {
        Response r = run(engineer, query("PART", "ALL", rule("nothing", "EQ", "1"), rule("name", "GT", "1"),
                rule("effectiveFrom", "EQ", "昨天"), rule("effectiveFrom", "OLDER", "-1"), rule("createdBy", "EQ", "abc"),
                rule("name", "CONTAINS", " "), rule("category", "EQ", "ME")));
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactly("rules[0]", "rules[1]", "rules[2]", "rules[3]", "rules[4]", "rules[5]", "rules[6]");
    }

    // ---- 儲存與分享 ----

    private Map<String, Object> overdue() {
        return query("PART", "ALL", rule("category", "EQ", categoryId), rule("checkedOutBy", "EQ", "ME"), rule("checkedOutAt", "OLDER", 3));
    }

    private static Response saveAs(ApiClient by, String name, boolean shared, Map<String, Object> query) {
        return by.post("/api/search/saved", Map.of("name", name, "shared", shared, "query", query));
    }

    @Test
    void sharedSearchUsesTheViewerAsMe() {
        ApiClient other = loginAs("RD_ENGINEER");
        long mine = createPart(name());
        long recent = createPart(name());
        long others = createPart(name());
        checkout(engineer, mine, 5);
        checkout(engineer, recent, 1);
        checkout(other, others, 5);
        long id = created(saveAs(engineer, "我出庫超過 3 天的零件", true, overdue())).path("id").asLong();
        assertThat(other.get("/api/search/saved").body().valueStream())
                .anyMatch(s -> s.path("id").asLong() == id && !s.path("mine").asBoolean());

        JsonNode opened = other.get("/api/search/saved/" + id).body();
        assertThat(opened.path("labels").get(0).asString()).contains(categoryCode);
        assertThat(opened.path("labels").get(1).isNull()).isTrue();
        Map<String, Object> query = json.convertValue(opened.path("query"), new TypeReference<Map<String, Object>>() {
        });
        assertThat(ids(run(other, query))).containsExactly(others);
        assertThat(ids(run(engineer, query))).containsExactly(mine);
    }

    @Test
    void onlyTheOwnerCanChange() {
        String name = unique("搜尋");
        long id = created(saveAs(engineer, name, true, overdue())).path("id").asLong();
        String uri = "/api/search/saved/" + id;
        Map<String, Object> change = Map.of("name", name + "改", "shared", false, "query", overdue(), "version", 1);
        assertThat(lead.put(uri, change).status()).isEqualTo(403);
        assertThat(delete(lead, uri).status()).isEqualTo(403);
        assertThat(admin.put(uri, change).status()).as("管理員也不能修改").isEqualTo(403);
        assertThat(engineer.put(uri, change).status()).isEqualTo(200);
        assertThat(engineer.put(uri, change).code()).isEqualTo("stale_version");
        assertThat(lead.get(uri).status()).as("取消分享後其他人看不到").isEqualTo(404);
        assertThat(delete(lead, uri).status()).isEqualTo(404);
        assertThat(lead.get("/api/search/saved").body().valueStream()).noneMatch(s -> s.path("id").asLong() == id);
        assertThat(delete(engineer, uri).status()).isEqualTo(204);
        assertThat(engineer.get(uri).status()).isEqualTo(404);
    }

    @Test
    void checksNameAndConditionsBeforeSaving() {
        String name = unique("搜尋");
        created(saveAs(engineer, name, false, overdue()));
        assertThat(saveAs(engineer, name, false, overdue()).code()).isEqualTo("duplicate_name");
        assertThat(saveAs(lead, name, false, overdue()).status()).as("不同人可以同名").isEqualTo(201);
        assertThat(saveAs(engineer, " ", false, overdue()).status()).isEqualTo(400);
        assertThat(saveAs(engineer, unique("搜尋"), false, query("PART", "ALL", rule("x", "EQ", "1"))).status()).isEqualTo(422);
    }
}
