package com.freeplm.phase;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.change.ChangeFixture;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/** 生命週期、檢查項目與團隊角色的設定。結束時恢復原本的階段，避免影響其他測試。 */
class LifecycleSettingTest extends ChangeFixture {

    private static final String PATH = "/api/settings/lifecycles/";

    private final Map<String, JsonNode> original = new HashMap<>();

    @BeforeEach
    void rememberSettings() {
        for (String kind : List.of("PRODUCT", "PROJECT")) {
            original.put(kind, setting(kind).path("published").path("config"));
        }
    }

    @AfterEach
    void restoreSettings() {
        original.forEach((kind, config) -> {
            JsonNode now = setting(kind);
            if (now.path("draftVersion").asInt() > 0) {
                discard(kind);
            }
            if (!now.path("published").path("config").equals(config)) {
                assertThat(admin.put(PATH + kind + "/draft", Map.of("config", config, "version", 0)).status()).isEqualTo(200);
                assertThat(publishPhases(kind).status()).isEqualTo(200);
            }
        });
    }

    // ---- 操作 ----

    private JsonNode setting(String kind) {
        return admin.get("/api/settings/lifecycles").body().valueStream().filter(s -> s.path("kind").asString().equals(kind))
                .findFirst().orElseThrow();
    }

    private Response save(String kind, Consumer<List<Map<String, Object>>> change) {
        JsonNode s = setting(kind);
        List<Map<String, Object>> phases = json.convertValue((s.path("draft").isNull() ? s.path("published").path("config") : s.path("draft"))
                .path("phases"), new TypeReference<ArrayList<Map<String, Object>>>() {
                });
        change.accept(phases);
        return admin.put(PATH + kind + "/draft", Map.of("config", Map.of("phases", phases), "version", s.path("draftVersion").asInt()));
    }

    private Response publishPhases(String kind) {
        return admin.post(PATH + kind + "/publish", Map.of("version", setting(kind).path("draftVersion").asInt()));
    }

    private Response discard(String kind) {
        return admin.send(HttpMethod.DELETE, PATH + kind + "/draft?version=" + setting(kind).path("draftVersion").asInt(), null);
    }

    private void change(String kind, Consumer<List<Map<String, Object>>> change) {
        Response saved = save(kind, change);
        assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
        assertThat(publishPhases(kind).status()).isEqualTo(200);
    }

    private static Map<String, Object> phase(String label, String category, boolean ec, Object... gates) {
        return new HashMap<>(Map.of("label", label, "category", category, "requiresEc", ec, "gates", List.of(gates)));
    }

    private static Map<String, Object> manualGate(String description, long role) {
        return Map.of("kind", "MANUAL", "description", description, "teamRoleId", role, "required", true);
    }

    private static Map<String, Object> auto(String check) {
        return Map.of("kind", "AUTO", "checkCode", check, "description", "自動檢查", "required", true);
    }

    private JsonNode product(long id) {
        return admin.get("/api/products/" + id).body();
    }

    private static List<String> labels(JsonNode product) {
        return product.path("progress").path("phases").valueStream().map(p -> p.path("label").asString()).toList();
    }

    private JsonNode role(ApiClient by, long id) {
        return by.get("/api/settings/team-roles").body().valueStream().filter(r -> r.path("role").path("id").asLong() == id)
                .findFirst().orElseThrow();
    }

    private Response updateRole(long id, Map<String, Object> changes) {
        JsonNode r = role(admin, id).path("role");
        Map<String, Object> body = new HashMap<>(Map.of("label", r.path("label").asString(), "canEdit", r.path("canEdit").asBoolean(),
                "canManage", r.path("canManage").asBoolean(), "active", r.path("active").asBoolean(), "version", r.path("version").asInt()));
        body.putAll(changes);
        return admin.put("/api/settings/team-roles/" + id, body);
    }

    private Response deleteRole(long id) {
        return admin.send(HttpMethod.DELETE,
                "/api/settings/team-roles/" + id + "?version=" + role(admin, id).path("role").path("version").asInt(), null);
    }

    private long newRole() {
        return created(admin.post("/api/settings/team-roles", Map.of("label", unique("測試代表"), "canEdit", false, "canManage", false)))
                .path("role").path("id").asLong();
    }

    // ---- 生命週期 ----

    @Test
    void onlyNewProductsUsePublishedPhases() {
        List<String> before = labels(product(productId));
        assertThat(before).containsExactly("概念", "開發", "試產", "量產", "停產");
        assertThat(save("PRODUCT", p -> {
            p.add(1, phase("可行性", "PLANNING", false, manualGate("市場分析已完成", role("PRODUCT_MANAGER"))));
            p.get(3).put("requiresEc", true);
        }).status()).isEqualTo(200);
        long draftOnly = product(engineer);
        assertThat(labels(product(draftOnly))).as("草稿不影響新產品").isEqualTo(before);

        assertThat(publishPhases("PRODUCT").status()).isEqualTo(200);
        long created = product(engineer);
        assertThat(labels(product(created))).containsExactly("概念", "可行性", "開發", "試產", "量產", "停產");
        assertThat(labels(product(productId))).as("既有產品沿用建立時的設定").isEqualTo(before);
        JsonNode phases = product(created).path("progress").path("phases");
        assertThat(phases.path(3).path("requiresEc").asBoolean()).isTrue();
        assertThat(phases.path(1).path("code").asString()).isNotBlank();
        assertThat(phases.path(2).path("code").asString()).as("同一階段的代碼不變").isEqualTo("DEVELOPMENT");

        // 新產品的審查單使用新的檢查項目
        long target = phases.path(1).path("id").asLong();
        long form = created(lead.post("/api/phase-reviews/subjects/PRODUCT/" + created, Map.of("targetPhaseId", target, "note", "")))
                .path("formId").asLong();
        assertThat(admin.get("/api/phase-reviews/" + form).body().path("checks").path(0).path("result").path("description").asString())
                .isEqualTo("市場分析已完成");
        assertThat(setting("PRODUCT").path("draft").isNull()).isTrue();
        assertThat(admin.get("/api/audit-logs?subjectType=LIFECYCLE").body().toString()).contains("可行性", "市場分析已完成");
    }

    @Test
    void pilotRequiresEcOnlyForNewProducts() {
        change("PRODUCT", p -> p.get(2).put("requiresEc", true));
        long created = product(engineer);
        for (long id : List.of(productId, created)) {
            jdbc.sql("UPDATE product SET phase_id = (SELECT s.id FROM lifecycle_phase s JOIN lifecycle_phase c ON c.template_id = s.template_id"
                    + " WHERE c.id = product.phase_id AND s.code = 'PILOT') WHERE id = ?").param(id).update();
        }
        assertThat(product(created).path("product").path("requiresEc").asBoolean()).isTrue();
        assertThat(product(productId).path("product").path("requiresEc").asBoolean()).isFalse();
    }

    @Test
    void removedPhaseStaysInFilterWhileOccupied() {
        jdbc.sql("UPDATE product SET phase_id = (SELECT s.id FROM lifecycle_phase s JOIN lifecycle_phase c ON c.template_id = s.template_id"
                + " WHERE c.id = product.phase_id AND s.code = 'PILOT') WHERE id = ?").param(productId).update();
        change("PRODUCT", p -> p.remove(2));
        assertThat(engineer.get("/api/teams/PRODUCT/phases").body().valueStream().map(p -> p.path("code").asString())).contains("PILOT")
                .doesNotHaveDuplicates();
        assertThat(labels(product(product(engineer)))).doesNotContain("試產");
    }

    @Test
    void rejectsInvalidPhases() {
        long manager = role("PROJECT_MANAGER");
        Response r = save("PRODUCT", p -> {
            p.get(1).put("label", "概念");
            p.get(2).put("requiresEc", true);
            p.get(3).put("requiresEc", false);
            p.get(4).put("category", "CLOSED");
            p.get(0).put("gates", List.of(auto("NO_OPEN_FORMS"), manualGate("專案經理不在產品團隊", manager), auto("DOCUMENTS_RELEASED"),
                    auto("DOCUMENTS_RELEASED")));
        });
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactlyInAnyOrder("phases[0].gates[0].checkCode", "phases[0].gates[1].teamRoleId",
                "phases[0].gates[3].checkCode", "phases[1].label", "phases[3].requiresEc", "phases[4].category");

        Response project = save("PROJECT", p -> {
            p.get(1).put("requiresEc", true);
            p.add(phase("保固", "PRODUCTION", false));
        });
        assertThat(errorFields(project)).containsExactlyInAnyOrder("phases[1].requiresEc", "phases");
        assertThat(save("PRODUCT", p -> p.get(0).put("code", "UNKNOWN")).code()).isEqualTo("invalid_code");
        assertThat(save("PRODUCT", p -> p.subList(1, 5).clear()).status()).isEqualTo(422);
        assertThat(setting("PRODUCT").path("draft").isNull()).isTrue();
    }

    @Test
    void draftIsVersionedAndDiscardable() {
        assertThat(publishPhases("PROJECT").code()).isEqualTo("no_draft");
        assertThat(save("PROJECT", p -> p.get(0).put("label", "提案一")).status()).isEqualTo(200);
        assertThat(admin.put(PATH + "PROJECT/draft", Map.of("config", original.get("PROJECT"), "version", 0)).status()).as("他人已儲存").isEqualTo(409);
        assertThat(discard("PROJECT").status()).isEqualTo(200);
        assertThat(setting("PROJECT").path("published").path("config")).isEqualTo(original.get("PROJECT"));
    }

    // ---- 團隊角色 ----

    @Test
    void newRoleCanJoinTeamsAndApprove() {
        long id = newRole();
        String label = role(admin, id).path("role").path("label").asString();
        assertThat(engineer.get("/api/teams/PRODUCT/roles").body().toString()).contains(label);
        ApiClient tester = loginAs("VIEWER");
        ok(lead.post("/api/teams/PRODUCT/" + productId + "/members", Map.of("userId", userId(tester), "teamRoleId", id)));
        long form = submitted(manual("測試", "ANY", id));
        approve(form, tester);
        assertThat(state(form)).isEqualTo("APPROVED");
        assertThat(role(admin, id).path("role").path("members").asInt()).isEqualTo(1);
        assertThat(deleteRole(id).code()).isEqualTo("role_in_use");
    }

    @Test
    void editableRoleAllowsDedicatedParts() {
        long id = newRole();
        ApiClient other = loginAs("RD_ENGINEER");
        ok(lead.post("/api/teams/PRODUCT/" + productId + "/members", Map.of("userId", userId(other), "teamRoleId", id)));
        assertThat(other.post("/api/parts", dedicatedBody(name(), productId)).status()).isEqualTo(403);
        assertThat(updateRole(id, Map.of("canEdit", true)).status()).isEqualTo(200);
        assertThat(other.post("/api/parts", dedicatedBody(name(), productId)).status()).isEqualTo(201);
    }

    @Test
    void roleUsedBySettingsCannotBeDeactivated() {
        long id = newRole();
        long type = typeWith(manual("測試", "ANY", id));
        change("PRODUCT", p -> p.get(1).put("gates", List.of(manualGate("測試計畫已完成", id))));
        Response r = updateRole(id, Map.of("active", false));
        assertThat(r.code()).isEqualTo("role_in_use");
        assertThat(messages(r)).containsExactlyInAnyOrder("測試單 的簽核流程", "產品「開發」階段的檢查項目");
        publishFlow(type, rdStep("ANY"));
        change("PRODUCT", p -> p.get(1).put("gates", List.of()));

        assertThat(save("PRODUCT", p -> p.get(1).put("gates", List.of(manualGate("測試計畫已完成", id)))).status()).isEqualTo(200);
        assertThat(updateRole(id, Map.of("active", false)).status()).isEqualTo(200);
        assertThat(engineer.get("/api/teams/PRODUCT/roles").body().valueStream().map(x -> x.path("id").asLong())).doesNotContain(id);
        assertThat(errorFields(publishPhases("PRODUCT"))).as("草稿使用已停用的角色").containsExactly("phases[1].gates[0].teamRoleId");
    }

    @Test
    void builtinAndManagerRolesAreProtected() {
        long manager = role("PRODUCT_MANAGER");
        assertThat(updateRole(manager, Map.of("active", false)).code()).isEqualTo("manager_role");
        assertThat(updateRole(manager, Map.of("canManage", false)).code()).isEqualTo("manager_role");
        assertThat(deleteRole(role("PURCHASING_REP")).code()).isEqualTo("builtin_role");
        assertThat(admin.post("/api/settings/team-roles", Map.of("label", "品保代表", "canEdit", false, "canManage", false)).code())
                .isEqualTo("duplicate_label");
        assertThat(deleteRole(newRole()).status()).isEqualTo(204);
    }

    @Test
    void requiresLifecyclePermission() {
        for (ApiClient c : List.of(engineer, lead)) {
            assertThat(c.get("/api/settings/lifecycles").status()).isEqualTo(403);
            assertThat(c.post(PATH + "PRODUCT/publish", Map.of("version", 1)).status()).isEqualTo(403);
            assertThat(c.get("/api/settings/team-roles").status()).isEqualTo(403);
            assertThat(c.post("/api/settings/team-roles", Map.of("label", "x", "canEdit", true, "canManage", true)).status()).isEqualTo(403);
        }
    }
}
