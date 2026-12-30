package com.freeplm.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.access.DemoAccounts;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 以 demo profile 在全新資料庫啟動。使用自己的資料庫，不影響其他測試。 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class DemoDataTest {

    @SuppressWarnings("resource")
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withEnv("FREEPLM_DB_OWNER_PASSWORD", "owner-test")
            .withEnv("FREEPLM_DB_APP_PASSWORD", "app-test")
            .withCopyFileToContainer(MountableFile.forHostPath("db/init/01-roles.sh", 0755), "/docker-entrypoint-initdb.d/01-roles.sh")
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @Autowired
    private DemoData demo;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        int programPort;
        try (ServerSocket free = new ServerSocket(0)) {
            programPort = free.getLocalPort();
        }
        String storage = Path.of("target", "test-storage", UUID.randomUUID().toString()).toAbsolutePath().toString();
        registry.add("freeplm.demo.program-port", () -> programPort);
        registry.add("FREEPLM_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/freeplm");
        registry.add("FREEPLM_DB_OWNER_PASSWORD", () -> "owner-test");
        registry.add("FREEPLM_DB_APP_PASSWORD", () -> "app-test");
        registry.add("FREEPLM_STORAGE_PATHS", () -> storage);
        registry.add("FREEPLM_PROGRAM_HOSTS", () -> "");
        registry.add("FREEPLM_SECRET_KEY", () -> "test-program-key-0123456789-abcdef");
        registry.add("freeplm.program.poll-interval", () -> "100ms");
        registry.add("FREEPLM_JWT_SECRET", () -> "test-secret-0123456789-0123456789-abcdef");
        registry.add("FREEPLM_ADMIN_PASSWORD", () -> "initial-admin");
    }

    private List<String> texts(String sql) {
        return jdbc.sql(sql).query(String.class).list();
    }

    private Map<String, Object> counts() {
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM app_user) AS users, (SELECT count(*) FROM part) AS parts, (SELECT count(*) FROM bom) AS boms,
                       (SELECT count(*) FROM document) AS documents, (SELECT count(*) FROM form) AS forms,
                       (SELECT count(*) FROM company) AS companies, (SELECT count(*) FROM stored_file) AS files
                """).query().singleRow();
    }

    @Test
    void createsWorkingData() {
        assertThat(texts("""
                SELECT DISTINCT r.code FROM role r JOIN user_role x ON x.role_id = r.id JOIN app_user u ON u.id = x.user_id
                WHERE u.username != 'admin'
                """)).containsExactlyInAnyOrder("ADMIN", "RD_ENGINEER", "RD_MANAGER", "QA", "PURCHASING", "MANUFACTURING", "DOC_CONTROL", "VIEWER");
        assertThat(texts("SELECT p.code || ' ' || l.label FROM product p JOIN lifecycle_phase l ON l.id = p.phase_id ORDER BY 1"))
                .containsExactly("DL-300 量產", "TC-100 開發");
        assertThat(texts("SELECT code FROM project")).hasSize(1);
        assertThat(texts("SELECT DISTINCT t.code || ' ' || f.state_code FROM form f JOIN form_type_version v ON v.id = f.type_version_id JOIN form_type t ON t.id = v.form_type_id")).contains(
                "IC RELEASED", "IC IN_REVIEW", "IC CANCELLED", "BA RELEASED", "BA IN_REVIEW", "DC RELEASED", "DC DRAFT", "PR PASSED",
                "PR DRAFT", "ECR CLOSED", "ECR IN_PROGRESS", "ECR APPROVED", "ECR IN_REVIEW", "ECR REJECTED", "ECN CLOSED",
                "ECN RELEASED", "ECN IN_REVIEW", "ECN DRAFT");
        assertThat(texts("SELECT DISTINCT result FROM program_call WHERE status = 'SUCCEEDED'")).containsExactlyInAnyOrder("PASS", "ADD_APPROVAL");
        assertThat(texts("SELECT DISTINCT status FROM manufacturer_part")).containsExactlyInAnyOrder("APPROVED", "EVALUATING");
        assertThat(texts("SELECT name FROM saved_search")).hasSize(1);
    }

    /** 兩個成品都有三階以上的 BOM，並共用部分零件。 */
    @Test
    void productsShareParts() {
        DemoClient rd = new DemoClient("http://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + "/api", json, "rd",
                DemoAccounts.PASSWORD);
        List<List<String>> structures = new ArrayList<>();
        for (String number : List.of("DL-300W", "TC-100W")) {
            long id = jdbc.sql("SELECT id FROM part WHERE part_number = ?").param(number).query(Long.class).single();
            JsonNode rows = rd.get("/parts/" + id + "/structure?working=true");
            assertThat(rows.valueStream().mapToInt(r -> r.path("level").asInt()).max().orElse(0)).as("%s", rows).isGreaterThanOrEqualTo(3);
            structures.add(rows.valueStream().map(r -> r.path("partNumber").asString()).toList());
        }
        assertThat(structures.get(0)).containsAnyElementsOf(structures.get(1));
    }

    @Test
    void runsOnlyOnce() {
        Map<String, Object> before = counts();
        demo.run(new DefaultApplicationArguments());
        assertThat(counts()).isEqualTo(before);
    }
}
