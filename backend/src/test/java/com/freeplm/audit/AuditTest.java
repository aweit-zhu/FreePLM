package com.freeplm.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

class AuditTest extends IntegrationTest {

    @Autowired
    AuditService audit;
    @Autowired
    TransactionTemplate tx;

    private AuditService.Target target(long id) {
        return new AuditService.Target(AuditSubject.USER, id, "稽核測試" + id);
    }

    private long count(long subjectId) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE subject_label = ?").param("稽核測試" + subjectId)
                .query(Long.class).single();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE audit_log SET action = 'X'", "DELETE FROM audit_log", "TRUNCATE audit_log",
            "ALTER TABLE audit_log ADD COLUMN x int"})
    void applicationAccountCannotChangeRecords(String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update()).rootCause().message().containsAnyOf("permission denied",
                "must be owner");
    }

    @Test
    void onlyWhitelistedFieldsAreStored() {
        tx.executeWithoutResult(s -> audit.record(null, AuditAction.CREATE, target(9001), null,
                Map.of("displayName", "王小明", "passwordHash", "secret"), null));
        String after = jdbc.sql("SELECT after_data::text FROM audit_log WHERE subject_label = '稽核測試9001'")
                .query(String.class).single();
        assertThat(after).contains("王小明").doesNotContain("secret", "passwordHash");
    }

    @Test
    void recordIsRolledBackWithBusinessChange() {
        tx.executeWithoutResult(s -> {
            audit.record(null, AuditAction.CREATE, target(9002));
            s.setRollbackOnly();
        });
        assertThat(count(9002)).isZero();
        assertThatThrownBy(() -> audit.record(null, AuditAction.CREATE, target(9002), null, null, null))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void updateStoresOnlyChangedFields() {
        tx.executeWithoutResult(s -> {
            audit.recordUpdate(null, target(9003), Map.of("displayName", "螺絲", "active", true),
                    Map.of("displayName", "螺絲 M3", "active", true));
            audit.recordUpdate(null, target(9004), Map.of("active", true), Map.of("active", true));
        });
        var row = jdbc.sql("SELECT before_data::text AS b, after_data::text AS a FROM audit_log WHERE subject_label = '稽核測試9003'")
                .query().singleRow();
        assertThat(json.readTree((String) row.get("b"))).isEqualTo(json.readTree("{\"displayName\":\"螺絲\"}"));
        assertThat(json.readTree((String) row.get("a"))).isEqualTo(json.readTree("{\"displayName\":\"螺絲 M3\"}"));
        assertThat(count(9004)).isZero();
    }

    @Test
    void searchFiltersAndRequiresPermission() {
        String name = unique("audited");
        users.create(name, "VIEWER");
        anonymous().login(name, "wrong-password");
        anonymous().login(name, com.freeplm.access.TestUsers.PASSWORD);
        long id = jdbc.sql("SELECT id FROM app_user WHERE username = ?").param(name).query(Long.class).single();

        var admin = loginAs("ADMIN");
        var all = admin.get("/api/audit-logs?subjectType=USER&subject=" + name.toUpperCase()).body();
        assertThat(all.path("total").asInt()).isEqualTo(2);
        assertThat(all.path("items").get(0).path("action").asString()).isEqualTo("LOGIN");
        assertThat(all.path("items").get(0).path("actorName").asString()).isEqualTo(name + " 姓名");
        assertThat(all.path("items").get(1).path("action").asString()).isEqualTo("LOGIN_FAILED");
        assertThat(admin.get("/api/audit-logs?actorId=" + id).body().path("total").asInt()).isEqualTo(1);
        assertThat(admin.get("/api/audit-logs?actor=" + name.toUpperCase()).body().path("total").asInt()).isEqualTo(1);
        assertThat(admin.get("/api/audit-logs?action=LOGIN_FAILED&subjectId=" + id).body().path("total").asInt()).isEqualTo(1);
        assertThat(admin.get("/api/audit-logs?subjectId=" + id + "&to=2020-01-01T00:00:00Z").body().path("total").asInt()).isZero();
        assertThat(admin.get("/api/audit-logs?subjectId=" + id + "&from=2020-01-01T00:00:00Z").body().path("total").asInt()).isEqualTo(2);
        assertThat(admin.get("/api/audit-logs/subjects/USER/" + id).body().path("total").asInt()).isEqualTo(2);

        var engineer = loginAs("RD_ENGINEER");
        assertThat(engineer.get("/api/audit-logs").status()).isEqualTo(403);
        assertThat(engineer.get("/api/audit-logs/subjects/USER/" + id).status()).isEqualTo(403);
    }
}
