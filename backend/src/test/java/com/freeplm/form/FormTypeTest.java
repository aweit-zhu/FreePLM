package com.freeplm.form;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.form.FormConfig.NumberReset;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class FormTypeTest extends FormFixture {

    private static final LocalDate DEC = LocalDate.of(2026, 12, 31);

    @Autowired
    private FormService forms;
    @Autowired
    private FormTypeService types;

    private JsonNode builtin(String code) {
        return StreamSupport.stream(admin.get("/api/settings/form-types").body().spliterator(), false)
                .filter(t -> t.path("code").asString().equals(code)).findFirst().orElseThrow();
    }

    // ---- 內建單據 ----

    @Test
    void loadsSixBuiltinTypes() {
        Map<String, List<String>> states = Map.of(
                "IC", List.of("草稿", "簽核中", "已發行", "已否決", "已取消"),
                "BA", List.of("草稿", "簽核中", "已發行", "已否決", "已取消"),
                "DC", List.of("草稿", "簽核中", "已發行", "已否決", "已取消"),
                "ECR", List.of("草稿", "簽核中", "已核准", "執行中", "已結案", "已否決", "已取消"),
                "ECN", List.of("草稿", "簽核中", "已發行", "已結案", "已否決", "已取消"),
                "PR", List.of("草稿", "簽核中", "已通過", "已否決", "已取消"));
        states.forEach((code, labels) -> {
            JsonNode type = builtin(code);
            assertThat(type.path("builtin").asBoolean()).isTrue();
            // 其他測試可能已發布新版本，因此讀取載入的第 1 版
            FormConfig config = types.config(jdbc.sql("SELECT id FROM form_type_version WHERE form_type_id = ? AND version_no = 1")
                    .param(type.path("id").asLong()).query(Long.class).single());
            assertThat(config.states()).extracting(FormConfig.State::label).as(code).containsExactlyElementsOf(labels);
            // 內建設定本身也須通過發布檢查
            assertThat(FormConfigRules.check(config, Set.of(), h -> false)).as(code).isEmpty();
        });
        assertThat(builtin("ECR").path("published").path("config").path("fields")).hasSize(9);
    }

    @Test
    void lockedItemsCannotBeRemoved() {
        long id = builtin("DC").path("id").asLong();
        Response r = saveDraft(id, c -> {
            items(c, "fields").removeIf(f -> f.get("key").equals("description"));
            items(c, "states").removeIf(s -> s.get("code").equals("RELEASED"));
            items(c, "transitions").removeIf(t -> t.get("event").equals("REJECT"));
            items(c, "actions").clear();
        });
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactly("fields", "states", "transitions", "actions");
        assertThat(messages(r)).anyMatch(m -> m.contains("RELEASE"));
        assertThat(saveDraft(id, c -> items(c, "fields").get(1).put("requiredAt", "OPTIONAL")).status()).as("放寬必填").isEqualTo(422);
        assertThat(saveDraft(id, c -> items(c, "states").get(2).put("category", "TERMINATED")).status()).as("變更分類").isEqualTo(422);
        assertThat(settings(id).path("draft").isNull()).isTrue();
    }

    @Test
    void builtinCanBeRenamedAndExtended() {
        long id = builtin("DC").path("id").asLong();
        configure(id, c -> {
            c.put("name", "文件變更");
            items(c, "states").get(2).put("label", "已公布");
            items(c, "fields").add(field("客戶", "TEXT"));
        });
        JsonNode config = settings(id).path("published").path("config");
        assertThat(config.path("name").asString()).isEqualTo("文件變更");
        assertThat(config.path("fields").valueStream().filter(f -> f.path("locked").asBoolean())).hasSize(3);
        assertThat(config.path("fields").path(3).path("locked").asBoolean()).isFalse();
        assertThat(config.path("states").path(2).path("locked").asBoolean()).isTrue();
        // 核心資料尚未實作前不開放建立
        assertThat(create(engineer, builtin("ECR").path("id").asLong(), Map.of()).code()).isEqualTo("type_unavailable");
    }

    // ---- 設定與版本 ----

    @Test
    void requiresSettingPermission() {
        long id = newType().path("id").asLong();
        for (ApiClient c : List.of(engineer, lead, loginAs("DOC_CONTROL"))) {
            assertThat(c.get("/api/settings/form-types").status()).isEqualTo(403);
            assertThat(c.post("/api/settings/form-types", Map.of("code", "X1", "name", "x")).status()).isEqualTo(403);
            assertThat(c.post("/api/settings/form-types/" + id + "/publish", Map.of("version", 1)).status()).isEqualTo(403);
        }
    }

    @Test
    void createdTypeIsUsableAfterPublish() {
        JsonNode type = newType();
        long id = type.path("id").asLong();
        assertThat(type.path("published").isNull()).isTrue();
        assertThat(available(engineer, id)).isNull();
        assertThat(create(engineer, id, Map.of()).code()).isEqualTo("type_unavailable");
        assertThat(publish(id).status()).isEqualTo(200);
        assertThat(available(engineer, id).path("canCreate").asBoolean()).isTrue();
        assertThat(available(loginAs("VIEWER"), id).path("canCreate").asBoolean()).isFalse();
        assertThat(create(loginAs("VIEWER"), id, Map.of()).status()).isEqualTo(403);
        assertThat(admin.post("/api/settings/form-types", Map.of("code", type.path("code").asString().toLowerCase(), "name", "x")).code())
                .isEqualTo("duplicate_code");
        assertThat(publish(id).code()).isEqualTo("no_draft");

        assertThat(admin.put("/api/settings/form-types/" + id + "/active",
                Map.of("active", false, "version", settings(id).path("version").asInt())).status()).isEqualTo(200);
        assertThat(available(engineer, id)).isNull();
        assertThat(create(engineer, id, Map.of()).code()).isEqualTo("type_unavailable");
    }

    @Test
    void deactivatedTypeStaysSearchableWhenUsed() {
        long id = publishedType();
        long form = createForm(id);
        assertThat(admin.put("/api/settings/form-types/" + id + "/active",
                Map.of("active", false, "version", settings(id).path("version").asInt())).status()).isEqualTo(200);
        assertThat(available(engineer, id).path("active").asBoolean()).isFalse();
        assertThat(available(engineer, id).path("canCreate").asBoolean()).isFalse();
        assertThat(update(engineer, form, Map.of("title", "仍可編輯")).status()).isEqualTo(200);
    }

    private JsonNode available(ApiClient by, long id) {
        return StreamSupport.stream(by.get("/api/form-types").body().spliterator(), false)
                .filter(t -> t.path("id").asLong() == id).findFirst().orElse(null);
    }

    @Test
    void existingFormsKeepTheirVersion() {
        long id = publishedType(field("客戶名稱", "TEXT"));
        String key = key(id, "客戶名稱");
        long old = created(create(engineer, id, Map.of(key, "甲公司"))).path("form").path("id").asLong();

        assertThat(saveDraft(id, c -> {
            c.put("name", "新名稱");
            items(c, "fields").clear();
            items(c, "fields").add(field("數量", "NUMBER", "CREATE", Map.of()));
        }).status()).isEqualTo(200);
        assertThat(createForm(id)).as("草稿不影響新單據").isPositive();
        assertThat(publish(id).status()).isEqualTo(200);

        JsonNode before = form(engineer, old);
        assertThat(before.path("form").path("typeName").asString()).isEqualTo("測試單");
        assertThat(before.path("fields").path(0).path("label").asString()).isEqualTo("客戶名稱");
        assertThat(before.path("values").path(key).path("text").asString()).isEqualTo("甲公司");
        assertThat(update(engineer, old, Map.of("attributes", Map.of(key, "乙公司"))).status()).as("仍以原設定編輯").isEqualTo(200);

        String quantity = key(id, "數量");
        assertThat(quantity).as("屬性代碼不重複使用").isNotEqualTo(key);
        assertThat(errorFields(create(engineer, id, Map.of()))).containsExactly("attributes." + quantity);
        assertThat(created(create(engineer, id, Map.of(quantity, "3"))).path("form").path("typeName").asString()).isEqualTo("新名稱");
        assertThat(settings(id).path("published").path("versionNo").asInt()).isEqualTo(2);
    }

    @Test
    void publishedConfigIsImmutableInDatabase() {
        for (String sql : List.of("UPDATE form_field SET label = 'x'", "DELETE FROM form_state", "UPDATE form_action SET is_locked = false",
                "DELETE FROM form_transition", "DELETE FROM doc_comment")) {
            assertThatThrownBy(() -> jdbc.sql(sql).update()).rootCause().hasMessageContaining("permission denied");
        }
    }

    @Test
    void publishRequiresApprovalFlow() {
        long id = created(admin.post("/api/settings/form-types", Map.of("code", unique("T"), "name", "沒有流程"))).path("id").asLong();
        assertThat(errorFields(publish(id))).containsExactly("approvalFlow");
        publishFlow(id, manual("主管", "ANY", role("RD_LEAD")));
        assertThat(publish(id).status()).isEqualTo(200);
    }

    @Test
    void cannotRemoveFieldUsedByApprovalFlow() {
        long id = publishedType(field("數量", "NUMBER"));
        Map<String, Object> extra = manual("加簽", "ANY", role("QA_REP"));
        extra.put("condition", Map.of("match", "ALL", "rules",
                List.of(Map.of("source", "FIELD", "key", key(id, "數量"), "operator", "GT", "value", "5"))));
        publishFlow(id, manual("主管", "ANY", role("RD_LEAD")), extra);
        saveDraft(id, c -> items(c, "fields").clear());
        assertThat(messages(publish(id))).singleElement().asString().contains("加簽", "單據沒有的屬性");
    }

    @Test
    void discardsDraft() {
        long id = publishedType();
        saveDraft(id, c -> c.put("name", "改名"));
        int version = settings(id).path("version").asInt();
        assertThat(delete(admin, "/api/settings/form-types/" + id + "/draft?version=" + (version - 1)).code()).isEqualTo("stale_version");
        assertThat(delete(admin, "/api/settings/form-types/" + id + "/draft?version=" + version).body().path("draft").isNull()).isTrue();
    }

    @Test
    void publishListsAllProblems() {
        long id = newType().path("id").asLong();
        assertThat(saveDraft(id, c -> {
            c.put("numberPattern", "X-{SEQ:4}");
            items(c, "states").removeIf(s -> s.get("code").equals("DRAFT"));
            items(c, "fields").add(field("類別", "SELECT"));
            items(c, "fields").add(field("報告", "ATTACHMENT", "CREATE", Map.of()));
            items(c, "fields").add(field("報告", "CORE"));
            items(c, "actions").add(Map.of("event", "APPROVE", "handler", "UNKNOWN"));
        }).status()).as("草稿可以不完整").isEqualTo(200);
        Response r = publish(id);
        assertThat(r.status()).isEqualTo(422);
        assertThat(messages(r)).anyMatch(m -> m.contains("{YYYY}")).anyMatch(m -> m.contains("分類為「草稿」"))
                .anyMatch(m -> m.contains("缺少「送簽」")).anyMatch(m -> m.contains("至少需要一個選項"))
                .anyMatch(m -> m.contains("只能設為送簽時必填")).anyMatch(m -> m.contains("「報告」重複"))
                .anyMatch(m -> m.contains("不能使用這個類型")).anyMatch(m -> m.contains("UNKNOWN"));
        assertThat(settings(id).path("published").isNull()).isTrue();
    }

    @Test
    void manualTransitionsCannotBypassApproval() {
        long id = newType().path("id").asLong();
        long role = role("QA_REP");
        saveDraft(id, c -> items(c, "transitions").addAll(List.of(
                Map.of("from", "DRAFT", "to", "APPROVED", "event", "MANUAL", "teamRoleId", role),
                Map.of("from", "APPROVED", "to", "CANCELLED", "event", "MANUAL"),
                Map.of("from", "DRAFT", "to", "REJECTED", "event", "CANCEL"),
                Map.of("from", "DRAFT", "to", "NOWHERE", "event", "MANUAL"))));
        assertThat(messages(publish(id))).anyMatch(m -> m.contains("「草稿 → 已核准」不能使用「手動」"))
                .anyMatch(m -> m.contains("須指定可操作的團隊角色")).anyMatch(m -> m.contains("「取消」切換重複"))
                .anyMatch(m -> m.contains("不存在的狀態"));
    }

    // ---- 編號 ----

    @Test
    void validatesNumberPatterns() {
        assertThat(NumberPattern.problem("IC-{YYYY}{MM}-{SEQ:4}", NumberReset.MONTHLY)).isNull();
        assertThat(NumberPattern.problem("X{SEQ:1}", NumberReset.NEVER)).isNull();
        assertThat(NumberPattern.problem("IC-{YYYY}-{SEQ:4}", NumberReset.MONTHLY)).contains("{MM}");
        assertThat(NumberPattern.problem("IC-{MM}-{SEQ:4}", NumberReset.YEARLY)).contains("{YYYY}");
        assertThat(NumberPattern.problem("IC-{YYYY}", NumberReset.YEARLY)).contains("流水號");
        assertThat(NumberPattern.problem("{SEQ:4}{SEQ:4}", NumberReset.NEVER)).contains("一個流水號");
        assertThat(NumberPattern.problem("IC-{DD}-{SEQ:4}", NumberReset.NEVER)).contains("只能使用");
        assertThat(NumberPattern.problem("IC {SEQ:9}", NumberReset.NEVER)).contains("只能使用");
    }

    @Test
    void rejectsPatternUsedByAnotherType() {
        long id = newType().path("id").asLong();
        saveDraft(id, c -> c.put("numberPattern", "ECR-{YYYY}-{SEQ:4}"));
        assertThat(messages(publish(id))).singleElement().asString().contains("工程變更申請", "重複編號");
    }

    @Test
    void restartsNumbersEachMonth() {
        String prefix = unique("M");
        FormConfig monthly = pattern(prefix + "-{YYYY}{MM}-{SEQ:4}", NumberReset.MONTHLY);
        long type = publishedType();
        assertThat(number(type, monthly, DEC)).isEqualTo(prefix + "-202612-0001");
        assertThat(number(type, monthly, DEC)).isEqualTo(prefix + "-202612-0002");
        assertThat(number(type, monthly, DEC.plusDays(1))).isEqualTo(prefix + "-202701-0001");
        assertThat(number(type, monthly, DEC)).isEqualTo(prefix + "-202612-0003");
        FormConfig yearly = pattern(prefix + "-{YYYY}-{SEQ:2}", NumberReset.YEARLY);
        assertThat(number(type, yearly, DEC)).isEqualTo(prefix + "-2026-01");
        assertThat(number(type, yearly, DEC.plusDays(1))).isEqualTo(prefix + "-2027-01");
    }

    @Test
    void skipsNumbersAlreadyUsedAfterResetChange() {
        long id = newType().path("id").asLong();
        String pattern = unique("R") + "-{YYYY}{MM}-{SEQ:4}";
        configure(id, c -> c.putAll(Map.of("numberPattern", pattern, "numberReset", "MONTHLY")));
        String first = form(engineer, createForm(id)).path("form").path("formNumber").asString();
        configure(id, c -> c.put("numberReset", "NEVER"));
        String second = form(engineer, createForm(id)).path("form").path("formNumber").asString();
        assertThat(first).endsWith("-0001");
        assertThat(second).endsWith("-0002");
    }

    @Test
    void concurrentFormsGetUniqueNumbers() throws Exception {
        long id = publishedType();
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<String>> work = IntStream.range(0, 40)
                    .<Callable<String>>mapToObj(i -> () -> created(create(engineer, id, Map.of())).path("form").path("formNumber").asString())
                    .toList();
            Set<String> numbers = new HashSet<>();
            for (Future<String> f : pool.invokeAll(work)) {
                assertThat(numbers.add(f.get())).isTrue();
            }
            assertThat(numbers).hasSize(40).anyMatch(n -> n.endsWith("-0001")).anyMatch(n -> n.endsWith("-0040"));
        } finally {
            pool.shutdown();
        }
    }

    private String number(long typeId, FormConfig config, LocalDate date) {
        return transactions.execute(t -> forms.nextNumber(typeId, config, date));
    }

    private static FormConfig pattern(String pattern, NumberReset reset) {
        return new FormConfig("x", pattern, reset, List.of(), List.of(), List.of(), List.of());
    }
}
