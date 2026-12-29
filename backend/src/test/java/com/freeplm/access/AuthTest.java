package com.freeplm.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class AuthTest extends IntegrationTest {

    @Autowired
    AuthProperties properties;
    @Autowired
    AuthService service;

    private static final String ME = "/api/auth/me";

    private ApiClient withToken(String token) {
        ApiClient c = anonymous();
        c.cookies.put(AuthController.COOKIE, new Cookie(AuthController.COOKIE, token));
        return c;
    }

    private String token(ApiClient c) {
        return c.cookies.get(AuthController.COOKIE).getValue();
    }

    private long idOf(ApiClient c) {
        return c.get(ME).body().path("id").asLong();
    }

    private String issuedAgo(long userId, Duration ago) {
        return new TokenService(properties, Clock.offset(Clock.systemUTC(), ago.negated())).issue(userId, tokenVersion(userId));
    }

    private int tokenVersion(long id) {
        return jdbc.sql("SELECT token_version FROM app_user WHERE id = ?").param(id).query(Integer.class).single();
    }

    @Test
    void loginSetsProtectedCookie() {
        String name = users.create(unique("user"), "RD_ENGINEER");
        ApiClient c = anonymous();
        var response = c.login("  " + name.toUpperCase() + " ", TestUsers.PASSWORD);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().path("permissions").toString()).contains("part.edit");
        assertThat(response.raw().getHeaders("Set-Cookie")).anySatisfy(h -> assertThat(h)
                .startsWith("freeplm_token=").contains("HttpOnly", "Secure", "SameSite=Lax", "Max-Age=28800"));
        assertThat(c.get(ME).body().path("username").asString()).isEqualTo(name);
    }

    @Test
    void failureDoesNotRevealReason() {
        String name = users.create(unique("user"), "VIEWER");
        var wrong = anonymous().login(name, "wrong-password");
        var missing = anonymous().login(unique("nobody"), "wrong-password");
        assertThat(wrong.status()).isEqualTo(401);
        assertThat(missing.status()).isEqualTo(401);
        assertThat(wrong.body()).isEqualTo(missing.body());
        assertThat(wrong.body().path("detail").asString()).isEqualTo("帳號或密碼錯誤");
    }

    @Test
    void anonymousAndForgedTokensAreRejected() {
        assertThat(anonymous().get("/api/settings/users").status()).isEqualTo(401);
        assertThat(anonymous().get("/api/settings/users").code()).isEqualTo("unauthenticated");
        ApiClient c = loginAs("ADMIN");
        String token = token(c);
        int dot = token.lastIndexOf('.');
        char first = token.charAt(dot + 1);
        String forged = token.substring(0, dot + 1) + (first == 'A' ? 'B' : 'A') + token.substring(dot + 2);
        assertThat(withToken(forged).get(ME).status()).isEqualTo(401);
        assertThat(withToken("eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0.").get(ME).status()).isEqualTo(401);
        assertThat(withToken("garbage").get(ME).status()).isEqualTo(401);
    }

    @Test
    void tokenExpiresAfterEightHours() {
        long id = idOf(loginAs("VIEWER"));
        assertThat(withToken(issuedAgo(id, Duration.ofHours(8).minusMinutes(1))).get(ME).status()).isEqualTo(200);
        assertThat(withToken(issuedAgo(id, Duration.ofHours(8).plusSeconds(1))).get(ME).status()).isEqualTo(401);
    }

    @Test
    void writesRequireCsrfToken() {
        ApiClient c = loginAs("VIEWER");
        var response = c.exchange(HttpMethod.POST, "/api/auth/logout", null, false);
        assertThat(response.status()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("csrf_invalid");
        assertThat(c.get(ME).status()).isEqualTo(200);
    }

    @Test
    void loggedOutTokenCannotBeReused() {
        ApiClient c = loginAs("VIEWER");
        String copied = token(c);
        assertThat(c.post("/api/auth/logout", null).status()).isEqualTo(204);
        assertThat(c.cookies).doesNotContainKey(AuthController.COOKIE);
        assertThat(withToken(copied).get(ME).status()).isEqualTo(401);
        // 未到期的登出紀錄不會被清除
        service.deleteExpiredRevocations();
        assertThat(withToken(copied).get(ME).status()).isEqualTo(401);
    }

    @Test
    void fiveFailuresLockForFifteenMinutes() {
        String name = users.create(unique("user"), "VIEWER");
        for (int i = 0; i < 4; i++) {
            anonymous().login(name, "wrong-password");
        }
        assertThat(anonymous().login(name, TestUsers.PASSWORD).status()).isEqualTo(200);
        for (int i = 0; i < 5; i++) {
            anonymous().login(name, "wrong-password");
        }
        assertThat(anonymous().login(name, TestUsers.PASSWORD).status()).isEqualTo(401);
        long minutes = jdbc.sql("SELECT round(extract(epoch FROM locked_until - now()) / 60) FROM app_user WHERE username = ?")
                .param(name).query(Long.class).single();
        assertThat(minutes).isEqualTo(15);

        jdbc.sql("UPDATE app_user SET locked_until = now() - interval '1 second' WHERE username = ?").param(name).update();
        assertThat(anonymous().login(name, "wrong-password").status()).isEqualTo(401);
        assertThat(anonymous().login(name, TestUsers.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void changingPasswordEndsOtherLogins() {
        String name = users.create(unique("user"), "VIEWER");
        ApiClient a = anonymous();
        ApiClient b = anonymous();
        a.login(name, TestUsers.PASSWORD);
        b.login(name, TestUsers.PASSWORD);
        assertThat(a.post("/api/auth/password", Map.of("currentPassword", "nope", "newPassword", "another-one")).code())
                .isEqualTo("wrong_password");
        assertThat(a.post("/api/auth/password", Map.of("currentPassword", TestUsers.PASSWORD, "newPassword", "short")).code())
                .isEqualTo("password_length");
        assertThat(a.post("/api/auth/password", Map.of("currentPassword", TestUsers.PASSWORD, "newPassword", "another-one")).status())
                .isEqualTo(200);
        assertThat(a.get(ME).status()).isEqualTo(200);
        assertThat(b.get(ME).status()).isEqualTo(401);
        assertThat(anonymous().login(name, TestUsers.PASSWORD).status()).isEqualTo(401);
        assertThat(anonymous().login(name, "another-one").status()).isEqualTo(200);
    }

    @Test
    void changingPasswordDoesNotConflictWithAdminEdit() {
        ApiClient admin = loginAs("ADMIN");
        ApiClient target = loginAs("VIEWER");
        long id = idOf(target);
        var opened = admin.get("/api/settings/users/" + id).body();
        target.post("/api/auth/password", Map.of("currentPassword", TestUsers.PASSWORD, "newPassword", "another-one"));
        assertThat(admin.put("/api/settings/users/" + id, Map.of("displayName", "新姓名", "roleIds",
                java.util.List.of(opened.path("roles").get(0).path("id").asLong()), "version",
                opened.path("version").asInt())).status()).isEqualTo(200);
    }

    @Test
    void deactivatedAccountStopsAtNextRequest() {
        ApiClient admin = loginAs("ADMIN");
        ApiClient target = loginAs("RD_ENGINEER");
        long id = idOf(target);
        assertThat(admin.post("/api/settings/users/" + id + "/deactivate", Map.of("version", version(admin, id))).status())
                .isEqualTo(200);
        assertThat(target.get(ME).status()).isEqualTo(401);
        // 重新啟用後，停用前的權杖仍然無效
        assertThat(admin.post("/api/settings/users/" + id + "/activate", Map.of("version", version(admin, id))).status())
                .isEqualTo(200);
        assertThat(target.get(ME).status()).isEqualTo(401);
    }

    private int version(ApiClient admin, long id) {
        return admin.get("/api/settings/users/" + id).body().path("version").asInt();
    }

    @Test
    void resetPasswordAllowsOnlyChangeOrLogout() {
        ApiClient admin = loginAs("ADMIN");
        ApiClient target = loginAs("ADMIN");
        long id = idOf(target);
        String username = target.get(ME).body().path("username").asString();
        String temporary = admin.post("/api/settings/users/" + id + "/reset-password", null).body()
                .path("temporaryPassword").asString();
        assertThat(target.get(ME).status()).isEqualTo(401);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log a WHERE a::text LIKE '%' || ? || '%'").param(temporary)
                .query(Long.class).single()).isZero();

        assertThat(target.login(username, temporary).body().path("mustChangePassword").asBoolean()).isTrue();
        assertThat(target.get("/api/settings/users").code()).isEqualTo("password_change_required");
        assertThat(target.post("/api/auth/password",
                Map.of("currentPassword", temporary, "newPassword", "brand-new-password")).status()).isEqualTo(200);
        assertThat(target.get("/api/settings/users").status()).isEqualTo(200);
    }
}
