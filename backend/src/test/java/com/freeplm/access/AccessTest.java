package com.freeplm.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.IntegrationTest;
import com.freeplm.common.ApiException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class AccessTest extends IntegrationTest {

    private static final String USERS = "/api/settings/users";
    private static final String ROLES = "/api/settings/roles";

    @Autowired
    AccessMapper mapper;
    @Autowired
    AccessService service;
    @Autowired
    TransactionTemplate tx;

    private long roleId(String code) {
        return mapper.findRoleId(code);
    }

    private JsonNode me(ApiClient c) {
        return c.get("/api/auth/me").body();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "ADMIN | access.manage audit.view setting.master_data setting.attribute setting.lifecycle setting.form_type setting.workflow setting.program setting.storage ecr.create form.create",
            "RD_ENGINEER | part.edit document.edit change.part.create change.document.create ecr.create form.create",
            "RD_MANAGER | product.manage part.change_scope checkout.force_cancel ecr.create form.create",
            "QA | manufacturer_part.approve ecr.create form.create",
            "PURCHASING | supplier.manage ecr.create form.create",
            "MANUFACTURING | ecr.create form.create",
            "DOC_CONTROL | document.edit change.document.create part.waive_duplicate ecn.close ecr.create form.create",
            "VIEWER | ''"})
    void builtInRoleDefaults(String role, String expected) {
        Set<String> actual = json.convertValue(me(loginAs(role)).path("permissions"), json.getTypeFactory()
                .constructCollectionType(Set.class, String.class));
        assertThat(actual).containsExactlyInAnyOrderElementsOf(
                expected.isBlank() ? List.of() : List.of(expected.split(" ")));
        assertThat(actual).allMatch(Permission::exists);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RD_ENGINEER", "RD_MANAGER", "QA", "PURCHASING", "MANUFACTURING", "DOC_CONTROL", "VIEWER"})
    void settingsAreClosedToOtherRoles(String role) {
        ApiClient c = loginAs(role);
        for (String uri : List.of(USERS, ROLES, "/api/settings/permissions", "/api/audit-logs")) {
            assertThat(c.get(uri).status()).as(uri).isEqualTo(403);
        }
        String name = unique("blocked");
        assertThat(c.post(USERS, Map.of("username", name, "displayName", "x", "roleIds", List.of(roleId("ADMIN"))))
                .status()).isEqualTo(403);
        assertThat(mapper.usernameExists(name)).isFalse();
    }

    @Test
    void createsUserWithTemporaryPassword() {
        ApiClient admin = loginAs("ADMIN");
        String name = unique("newbie");
        Map<String, Object> request = Map.of("username", name.toUpperCase(), "displayName", " 王小明 ", "roleIds",
                List.of(roleId("RD_ENGINEER"), roleId("PURCHASING")));
        var created = admin.post(USERS, request);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().path("user").path("username").asString()).isEqualTo(name);
        assertThat(created.body().path("user").path("displayName").asString()).isEqualTo("王小明");
        assertThat(created.body().toString()).doesNotContain("passwordHash");

        ApiClient user = anonymous();
        var login = user.login(name, created.body().path("temporaryPassword").asString());
        assertThat(login.body().path("mustChangePassword").asBoolean()).isTrue();
        assertThat(login.body().path("permissions").toString()).contains("part.edit", "supplier.manage");
        assertThat(admin.post(USERS, request).code()).isEqualTo("duplicate_username");
        assertThat(admin.post(USERS, Map.of("username", unique("x"), "displayName", "無角色", "roleIds", List.of())).code())
                .isEqualTo("role_required");
        assertThat(admin.get(USERS + "?keyword=" + name).body().path("total").asInt()).isEqualTo(1);
    }

    @Test
    void customRoleTakesEffectOnNextRequest() {
        ApiClient admin = loginAs("ADMIN");
        ApiClient user = loginAs("VIEWER");
        long userId = me(user).path("id").asLong();
        String roleName = unique("資深工程師");
        JsonNode role = admin.post(ROLES, Map.of("name", roleName, "permissions", List.of("part.edit", "checkout.force_cancel"))).body();
        assertThat(admin.post(ROLES, Map.of("name", roleName, "permissions", List.of())).code()).isEqualTo("duplicate_role_name");
        assertThat(admin.post(ROLES, Map.of("name", unique("r"), "permissions", List.of("no.such"))).code()).isEqualTo("unknown_permission");

        JsonNode before = admin.get(USERS + "/" + userId).body();
        var update = Map.of("displayName", "新姓名", "roleIds", List.of(role.path("id").asLong()), "version", before.path("version").asInt());
        assertThat(admin.put(USERS + "/" + userId, update).status()).isEqualTo(200);
        assertThat(me(user).path("permissions").toString()).contains("part.edit", "checkout.force_cancel");
        assertThat(admin.put(USERS + "/" + userId, update).code()).isEqualTo("stale_version");

        String uri = ROLES + "/" + role.path("id").asLong();
        assertThat(admin.put(uri, Map.of("name", roleName, "active", true, "permissions", List.of("access.manage"),
                "version", role.path("version").asInt())).status()).isEqualTo(200);
        assertThat(user.get(USERS).status()).isEqualTo(200);
        assertThat(admin.put(uri, Map.of("name", roleName, "active", false, "permissions", List.of("access.manage"),
                "version", role.path("version").asInt() + 1)).status()).isEqualTo(200);
        assertThat(user.get(USERS).status()).isEqualTo(403);
        assertThat(admin.post(USERS, Map.of("username", unique("x"), "displayName", "x", "roleIds",
                List.of(role.path("id").asLong()))).code()).isEqualTo("role_unavailable");

        JsonNode log = admin.get("/api/audit-logs/subjects/USER/" + userId).body().path("items").get(0);
        assertThat(log.path("action").asString()).isEqualTo("UPDATE");
        assertThat(log.path("beforeData").path("roles").toString()).contains("檢視者");
        assertThat(log.path("afterData").path("roles").toString()).contains(roleName);
    }

    @Test
    void builtInRoleCannotBeDisabled() {
        ApiClient admin = loginAs("ADMIN");
        var viewer = mapper.findRole(roleId("VIEWER"));
        assertThat(admin.put(ROLES + "/" + viewer.id(), Map.of("name", viewer.name(), "active", false, "permissions",
                List.of(), "version", viewer.version())).code()).isEqualTo("builtin_role");
    }

    @Test
    void lastManagerCannotBeRemoved() {
        long adminId = me(loginAs("ADMIN")).path("id").asLong();
        long adminRole = roleId("ADMIN");
        assertLastManager(adminId, () -> service.deactivateUser(adminId, service.getUser(adminId).version(), adminId));
        assertLastManager(adminId, () -> service.updateUser(adminId, "x", Set.of(roleId("VIEWER")),
                service.getUser(adminId).version(), adminId));
        assertLastManager(adminId, () -> service.updateRole(adminRole, "系統管理員", true, Set.of("audit.view"),
                mapper.findRole(adminRole).version(), adminId));
        assertThat(service.getUser(adminId).active()).isTrue();
    }

    /** 在會回復的交易中先停用其他管理者，避免影響其他測試。 */
    private void assertLastManager(long adminId, ThrowingCallable action) {
        tx.executeWithoutResult(s -> {
            s.setRollbackOnly();
            jdbc.sql("UPDATE app_user SET active = false WHERE id <> ?").param(adminId).update();
            assertThatThrownBy(action).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.code()).isEqualTo("last_manager"));
        });
    }

    @Test
    void initialAdminMustChangePassword() {
        ApiClient c = anonymous();
        assertThat(c.login("admin", "initial-admin").body().path("mustChangePassword").asBoolean()).isTrue();
        assertThat(c.get(USERS).code()).isEqualTo("password_change_required");
    }
}
