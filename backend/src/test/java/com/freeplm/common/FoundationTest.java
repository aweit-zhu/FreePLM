package com.freeplm.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.IntegrationTest;
import com.freeplm.access.DemoAccounts;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

class FoundationTest extends IntegrationTest {

    @Autowired
    NumberSequence sequence;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    ApplicationContext context;

    @Test
    void connectsAsApplicationAccount() {
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("freeplm_app");
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("17");
    }

    /** 示範帳號的密碼是公開的，一般環境不可建立。 */
    @Test
    void demoDataIsNotLoadedByDefault() {
        assertThat(context.getBeansOfType(DemoAccounts.class)).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE username IN ('sysadmin', 'rd', 'lead')").query(Integer.class).single()).isZero();
    }

    @Test
    void concurrentNumbersAreUniqueAndContinuous() throws Exception {
        String key = unique("SEQ");
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Long>> jobs = IntStream.range(0, 200)
                    .<Callable<Long>>mapToObj(i -> () -> tx.execute(s -> sequence.next(key))).toList();
            List<Long> numbers = pool.invokeAll(jobs).stream().map(FoundationTest::get).toList();
            assertThat(numbers).containsExactlyInAnyOrderElementsOf(
                    LongStream.rangeClosed(1, 200).boxed().collect(Collectors.toList()));
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void rolledBackNumberIsReused() {
        String key = unique("SEQ");
        tx.executeWithoutResult(s -> {
            sequence.next(key);
            s.setRollbackOnly();
        });
        assertThat(tx.<Long>execute(s -> sequence.next(key))).isEqualTo(1L);
    }

    @Test
    void errorsUseProblemDetails() {
        var admin = loginAs("ADMIN");
        var missing = admin.get("/api/settings/users/999999");
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.raw().getContentType()).startsWith("application/problem+json");
        assertThat(missing.code()).isEqualTo("not_found");

        var badPage = admin.get("/api/settings/users?size=101");
        assertThat(badPage.status()).isEqualTo(400);
        assertThat(badPage.code()).isEqualTo("validation_failed");
        assertThat(badPage.body().path("errors").get(0).path("field").asString()).isEqualTo("size");

        var nullElement = admin.post("/api/settings/roles",
                Map.of("name", unique("空值"), "permissions", Collections.singletonList(null)));
        assertThat(nullElement.status()).isEqualTo(400);
        assertThat(nullElement.body().path("errors").get(0).path("field").asString()).isEqualTo("permissions");

        var badType = admin.get("/api/settings/users/abc");
        assertThat(badType.status()).isEqualTo(400);
        assertThat(badType.code()).isEqualTo("bad_request");
        assertThat(admin.get("/api/unknown").status()).isEqualTo(404);
    }

    @Test
    void openApiAndHealthAreAvailable() {
        assertThat(anonymous().get("/api/openapi").body().path("paths").has("/api/auth/login")).isTrue();
        assertThat(anonymous().get("/api/docs").status()).isIn(200, 302);
        assertThat(anonymous().get("/api/swagger-ui/index.html").status()).isEqualTo(200);
        assertThat(anonymous().get("/actuator/health").body().path("status").asString()).isEqualTo("UP");
    }

    private static Long get(Future<Long> f) {
        try {
            return f.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
