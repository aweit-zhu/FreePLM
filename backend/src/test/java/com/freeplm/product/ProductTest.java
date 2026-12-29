package com.freeplm.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.IntegrationTest;
import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.access.UnfinishedWorkProvider.UnfinishedWork;
import com.freeplm.common.ApiException;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.lifecycle.FakeTeamWork;
import com.freeplm.lifecycle.TeamSubject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class ProductTest extends IntegrationTest {

    @Autowired
    EditScopePolicy policy;
    @Autowired
    FakeTeamWork fakeWork;

    private ApiClient lead;
    private ApiClient manager;
    private long managerId;

    @BeforeEach
    void setUp() {
        lead = loginAs("RD_MANAGER");
        manager = loginAs("VIEWER");
        managerId = id(manager);
    }

    private long id(ApiClient c) {
        return c.get("/api/auth/me").body().path("id").asLong();
    }

    private long roleId(String code) {
        return jdbc.sql("SELECT id FROM team_role WHERE code = ?").param(code).query(Long.class).single();
    }

    private long createProduct() {
        var r = lead.post("/api/products", Map.of("code", unique("PD-"), "name", "測試產品", "managerId", managerId));
        assertThat(r.status()).isEqualTo(201);
        return r.body().path("product").path("id").asLong();
    }

    private Map<String, Object> projectBody(Set<Long> productIds) {
        return new HashMap<>(Map.of("code", unique("PJ-"), "name", "測試專案", "startDate", "2027-01-01", "endDate",
                "2027-12-31", "productIds", productIds, "managerId", managerId));
    }

    private long createProject(Long... productIds) {
        var r = lead.post("/api/projects", projectBody(Set.of(productIds)));
        assertThat(r.status()).isEqualTo(201);
        return r.body().path("project").path("id").asLong();
    }

    private static String members(TeamSubject team) {
        return "/api/teams/" + team.kind() + "/" + team.id() + "/members";
    }

    private ApiClient.Response add(ApiClient by, TeamSubject team, long userId, String role) {
        return by.post(members(team), Map.of("userId", userId, "teamRoleId", roleId(role)));
    }

    private JsonNode member(TeamSubject team, long userId, String role) {
        for (JsonNode m : lead.get(members(team)).body().path("members")) {
            if (m.path("userId").asLong() == userId && m.path("roleCode").asString().equals(role)) {
                return m;
            }
        }
        throw new AssertionError("找不到成員");
    }

    private ApiClient.Response leave(ApiClient by, TeamSubject team, long userId, String role) {
        return by.post(members(team) + "/" + member(team, userId, role).path("id").asLong() + "/leave", null);
    }

    // ---- 3.1 產品、專案與階段 ----

    @Test
    void createsProductInFirstPhaseWithManager() {
        String code = unique("tc-");
        Map<String, Object> body = Map.of("code", " " + code + " ", "name", " 溫控器 ", "managerId", managerId);
        var created = lead.post("/api/products", body);
        assertThat(created.status()).isEqualTo(201);
        JsonNode detail = created.body();
        assertThat(detail.path("product").path("code").asString()).isEqualTo(code.toUpperCase());
        assertThat(detail.path("product").path("name").asString()).isEqualTo("溫控器");
        assertThat(detail.path("product").path("managers").asString()).isNotBlank();
        assertThat(detail.path("progress").path("phases").findValuesAsString("label"))
                .containsExactly("概念", "開發", "試產", "量產", "停產");
        assertThat(detail.path("progress").path("phases").findValuesAsString("requiresEc"))
                .containsExactly("false", "false", "false", "true", "true");
        assertThat(detail.path("progress").path("currentId").asLong())
                .isEqualTo(detail.path("progress").path("phases").get(0).path("id").asLong());
        assertThat(detail.path("progress").path("history").findValuesAsString("label")).containsExactly("概念");

        assertThat(lead.post("/api/products", body).code()).isEqualTo("duplicate_code");
        assertThat(manager.post("/api/products", body).status()).isEqualTo(403);
        assertThat(lead.post("/api/products", Map.of("code", unique("X"), "name", "x", "managerId", 0)).code())
                .isEqualTo("user_unavailable");
        assertThat(lead.post("/api/products", Map.of("code", "有 空白", "name", "x", "managerId", managerId)).status())
                .isEqualTo(400);
        JsonNode found = manager.get("/api/products?keyword=" + code + "&phase=CONCEPT").body();
        assertThat(found.path("total").asInt()).isEqualTo(1);
        assertThat(manager.get("/api/products?keyword=" + code + "&phase=PILOT").body().path("total").asInt()).isZero();
    }

    @Test
    void phaseCannotBeChangedDirectly() {
        long id = createProduct();
        JsonNode detail = manager.get("/api/products/" + id).body();
        long next = detail.path("progress").path("phases").get(1).path("id").asLong();
        assertThat(lead.put("/api/products/" + id, Map.of("name", "x", "phaseId", next, "version", 1)).code())
                .isEqualTo("phase_review_required");
        long project = createProject(id);
        assertThat(lead.put("/api/projects/" + project, Map.of("name", "x", "startDate", "2027-01-01", "endDate",
                "2027-01-02", "productIds", Set.of(id), "phaseId", next, "version", 1)).code())
                .isEqualTo("phase_review_required");
        assertThat(manager.get("/api/products/" + id).body().path("progress")).isEqualTo(detail.path("progress"));
        assertThat(manager.get("/api/products/" + id).body().path("product")).isEqualTo(detail.path("product"));
    }

    @Test
    void productManagerEditsButOthersCannot() {
        long id = createProduct();
        ApiClient outsider = loginAs("RD_ENGINEER");
        Map<String, Object> body = Map.of("name", "新名稱", "description", "說明", "version", 1);
        assertThat(outsider.put("/api/products/" + id, body).status()).isEqualTo(403);
        assertThat(outsider.get("/api/products/" + id).body().path("canEdit").asBoolean()).isFalse();
        var updated = manager.put("/api/products/" + id, body);
        assertThat(updated.body().path("product").path("name").asString()).isEqualTo("新名稱");
        assertThat(manager.put("/api/products/" + id, body).code()).isEqualTo("stale_version");
        JsonNode history = outsider.get("/api/audit-logs/subjects/PRODUCT/" + id).body().path("items");
        assertThat(history.findValuesAsString("action")).containsExactly("UPDATE", "MEMBER_ADDED", "CREATE");
    }

    @Test
    void projectsAndProductsAreManyToMany() {
        long a = createProduct();
        long b = createProduct();
        long first = createProject(a, b);
        long second = createProject(a);
        assertThat(manager.get("/api/projects/" + first).body().path("products").findValuesAsString("id"))
                .containsExactlyInAnyOrder("" + a, "" + b);
        assertThat(manager.get("/api/products/" + a).body().path("projects").findValuesAsString("id"))
                .containsExactlyInAnyOrder("" + first, "" + second);
        assertThat(manager.get("/api/projects/" + first).body().path("progress").path("phases")
                .findValuesAsString("label")).containsExactly("提案", "規劃", "EVT", "DVT", "PVT", "結案");

        Map<String, Object> body = Map.of("name", "改名", "startDate", "2027-01-01", "endDate", "2027-06-30",
                "productIds", Set.of(b), "version", 1);
        assertThat(manager.put("/api/projects/" + first, body).body().path("products").findValuesAsString("id"))
                .containsExactly("" + b);
    }

    @Test
    void rejectsInvalidProject() {
        long product = createProduct();
        Map<String, Object> body = projectBody(Set.of(product));
        assertThat(lead.post("/api/projects", body).status()).isEqualTo(201);
        assertThat(lead.post("/api/projects", body).code()).isEqualTo("duplicate_code");
        body.put("code", unique("PJ-"));
        assertThat(manager.post("/api/projects", body).status()).isEqualTo(403);
        body.put("productIds", Set.of());
        assertThat(lead.post("/api/projects", body).code()).isEqualTo("product_required");
        body.put("productIds", Set.of(0));
        assertThat(lead.post("/api/projects", body).code()).isEqualTo("product_not_found");
        body.put("endDate", "2026-12-31");
        assertThat(lead.post("/api/projects", body).code()).isEqualTo("invalid_period");
    }

    @Test
    void referencedProductCannotBeDeleted() {
        long used = createProduct();
        createProject(used);
        assertThat(lead.send(HttpMethod.DELETE, "/api/products/" + used + "?version=1", null).code()).isEqualTo("in_use");
        assertThat(lead.get(members(TeamSubject.product(used))).body().path("members").size()).isEqualTo(1);

        long unused = createProduct();
        assertThat(manager.send(HttpMethod.DELETE, "/api/products/" + unused + "?version=1", null).status()).isEqualTo(403);
        assertThat(lead.send(HttpMethod.DELETE, "/api/products/" + unused + "?version=9", null).code())
                .isEqualTo("stale_version");
        assertThat(lead.send(HttpMethod.DELETE, "/api/products/" + unused + "?version=1", null).status()).isEqualTo(204);
        assertThat(lead.get("/api/products/" + unused).status()).isEqualTo(404);
    }

    // ---- 3.2 團隊 ----

    @Test
    void onlyManagerMaintainsMembers() {
        TeamSubject team = TeamSubject.product(createProduct());
        ApiClient member = loginAs("RD_ENGINEER");
        long other = id(loginAs("QA"));
        assertThat(add(manager, team, id(member), "RD_MEMBER").status()).isEqualTo(201);
        assertThat(add(manager, team, id(member), "QA_REP").status()).isEqualTo(201);
        assertThat(add(manager, team, id(member), "RD_MEMBER").code()).isEqualTo("duplicate_member");
        assertThat(add(member, team, other, "QA_REP").status()).isEqualTo(403);
        assertThat(leave(member, team, managerId, "PRODUCT_MANAGER").status()).isEqualTo(403);
        assertThat(add(manager, team, other, "PROJECT_MANAGER").code()).isEqualTo("role_unavailable");
        assertThat(manager.get("/api/teams/PRODUCT/roles").body().findValuesAsString("code"))
                .contains("PRODUCT_MANAGER", "RD_MEMBER").doesNotContain("PROJECT_MANAGER");
        // 研發主管只能指派經理
        assertThat(add(lead, team, other, "QA_REP").status()).isEqualTo(403);
        assertThat(add(lead, team, other, "PRODUCT_MANAGER").status()).isEqualTo(201);
        assertThat(add(manager, TeamSubject.product(0), other, "QA_REP").status()).isEqualTo(404);
    }

    @Test
    void lastManagerNeedsActiveSuccessorAndDatesAreKept() {
        TeamSubject team = TeamSubject.product(createProduct());
        assertThat(leave(manager, team, managerId, "PRODUCT_MANAGER").code()).isEqualTo("last_team_manager");
        ApiClient successor = loginAs("RD_ENGINEER");
        long successorId = id(successor);
        assertThat(add(manager, team, successorId, "PRODUCT_MANAGER").status()).isEqualTo(201);
        jdbc.sql("UPDATE app_user SET active = false WHERE id = ?").param(successorId).update();
        assertThat(leave(manager, team, managerId, "PRODUCT_MANAGER").code()).isEqualTo("last_team_manager");
        jdbc.sql("UPDATE app_user SET active = true WHERE id = ?").param(successorId).update();

        assertThat(leave(manager, team, managerId, "PRODUCT_MANAGER").status()).isEqualTo(204);
        String today = LocalDate.now(ZoneId.of("Asia/Taipei")).toString();
        JsonNode former = member(team, managerId, "PRODUCT_MANAGER");
        assertThat(former.path("joinedOn").asString()).isEqualTo(today);
        assertThat(former.path("leftOn").asString()).isEqualTo(today);
        assertThat(manager.put("/api/products/" + team.id(), Map.of("name", "x", "version", 1)).status()).isEqualTo(403);
        assertThat(add(successor, team, managerId, "MEMBER").status()).isEqualTo(201);
    }

    @Test
    void concurrentRemovalKeepsOneManager() throws Exception {
        TeamSubject team = TeamSubject.product(createProduct());
        ApiClient second = loginAs("VIEWER");
        long secondId = id(second);
        assertThat(add(manager, team, secondId, "PRODUCT_MANAGER").status()).isEqualTo(201);
        String removeSecond = members(team) + "/" + member(team, secondId, "PRODUCT_MANAGER").path("id").asLong() + "/leave";
        String removeFirst = members(team) + "/" + member(team, managerId, "PRODUCT_MANAGER").path("id").asLong() + "/leave";
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> {
                start.await();
                return manager.post(removeSecond, null).status();
            });
            var b = pool.submit(() -> {
                start.await();
                return second.post(removeFirst, null).status();
            });
            start.countDown();
            assertThat(List.of(a.get(), b.get())).containsOnlyOnce(204);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void memberWithUnfinishedWorkCannotLeave() {
        TeamSubject team = TeamSubject.product(createProduct());
        long userId = id(loginAs("RD_ENGINEER"));
        add(manager, team, userId, "RD_MEMBER");
        add(manager, team, userId, "MEMBER");
        fakeWork.work.put(userId, new UnfinishedWork("出庫中", "P-0001"));
        // 還有其他角色時仍在團隊中
        assertThat(leave(manager, team, userId, "MEMBER").status()).isEqualTo(204);
        var blocked = leave(manager, team, userId, "RD_MEMBER");
        assertThat(blocked.code()).isEqualTo("unfinished_work");
        assertThat(blocked.body().path("errors").toString()).contains("出庫中：P-0001");
        fakeWork.work.remove(userId);
        assertThat(leave(manager, team, userId, "RD_MEMBER").status()).isEqualTo(204);
    }

    @Test
    void userSettingsShowTeams() {
        long product = createProduct();
        ApiClient admin = loginAs("ADMIN");
        JsonNode user = admin.get("/api/settings/users/" + managerId).body();
        assertThat(user.path("teams").toString()).contains("測試產品（產品經理）");
        JsonNode result = admin.post("/api/settings/users/" + managerId + "/deactivate",
                Map.of("version", user.path("version").asInt())).body();
        assertThat(result.path("unfinishedWork").toString()).contains("團隊角色", "測試產品（產品經理）");
        assertThat(lead.get("/api/products/" + product).status()).isEqualTo(200);
        assertThat(lead.get("/api/people?keyword=" + user.path("username").asString()).body().size()).isZero();
    }

    // ---- 3.3 編輯範圍 ----

    private CurrentUser user(long id, boolean permitted) {
        return new CurrentUser(id, "u", "u", false, permitted ? Set.of(Permission.PART_EDIT.code()) : Set.of(),
                UUID.randomUUID(), Instant.now());
    }

    private boolean canEdit(long userId, Long... products) {
        return policy.canEdit(user(userId, true), Permission.PART_EDIT, List.of(products));
    }

    @ParameterizedTest
    @CsvSource({
            "true, RD_MEMBER, PRODUCT, true", "true, RD_MEMBER, PROJECT, true",
            "true, PRODUCT_MANAGER, PRODUCT, false", "true, PROJECT_MANAGER, PROJECT, false",
            "true, RD_LEAD, PRODUCT, false", "true, QA_REP, PRODUCT, false", "true, PURCHASING_REP, PRODUCT, false",
            "true, MANUFACTURING_REP, PRODUCT, false", "true, DOC_CONTROL_REP, PRODUCT, false",
            "true, MEMBER, PROJECT, false", "true, , PRODUCT, false",
            "false, RD_MEMBER, PRODUCT, false", "false, RD_MEMBER, PROJECT, false", "false, , PRODUCT, false"})
    void dedicatedDataNeedsPermissionAndTeamRole(boolean permitted, String role, TeamSubject.Kind kind, boolean expected) {
        long product = createProduct();
        long project = createProject(product);
        long userId = id(loginAs("VIEWER"));
        if (role != null) {
            TeamSubject team = TeamSubject.of(kind, kind == TeamSubject.Kind.PRODUCT ? product : project);
            assertThat(add(manager, team, userId, role).status()).isEqualTo(201);
        }
        CurrentUser user = user(userId, permitted);
        assertThat(policy.canEdit(user, Permission.PART_EDIT, List.of(product))).isEqualTo(expected);
        // 共用資料只看系統權限
        assertThat(policy.canEdit(user, Permission.PART_EDIT, List.of())).isEqualTo(permitted);
        if (!expected) {
            assertThatThrownBy(() -> policy.requireEdit(user, Permission.PART_EDIT, List.of(product)))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code())
                            .isEqualTo(permitted ? "not_in_team" : "permission_required"));
        }
    }

    @Test
    void scopeFollowsAnyProductAndProjectState() {
        long a = createProduct();
        long b = createProduct();
        long project = createProject(a);
        long inProduct = id(loginAs("VIEWER"));
        long inProject = id(loginAs("VIEWER"));
        add(manager, TeamSubject.product(a), inProduct, "RD_MEMBER");
        add(manager, TeamSubject.project(project), inProject, "RD_MEMBER");
        assertThat(canEdit(inProduct, b, a)).isTrue();
        assertThat(canEdit(inProduct, b)).isFalse();
        assertThat(canEdit(inProject, b)).isFalse();
        for (String state : List.of("CLOSED", "CANCELLED", "PAUSED")) {
            jdbc.sql("UPDATE project SET run_state = ? WHERE id = ?").params(state, project).update();
            assertThat(canEdit(inProject, a)).as(state).isFalse();
            assertThat(canEdit(inProduct, a)).as(state).isTrue();
        }
        leave(manager, TeamSubject.product(a), inProduct, "RD_MEMBER");
        assertThat(canEdit(inProduct, a)).isFalse();
    }
}
