package com.freeplm;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.access.TestUsers;
import com.freeplm.integration.ProgramServer;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;

/**
 * 以真實 PostgreSQL 執行的整合測試。所有測試共用一個容器，並使用與正式環境相同的帳號建立方式；
 * 測試資料以 {@link #unique(String)} 命名，互不影響。
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTest {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    /** 核准的儲存路徑。NOT_MOUNTED 的資料夾不存在，用於測試尚未掛載的硬碟。 */
    protected static final Path STORAGE = Path.of("target", "test-storage", UUID.randomUUID().toString()).toAbsolutePath();
    protected static final Path STORAGE_A = STORAGE.resolve("a");
    protected static final Path STORAGE_B = STORAGE.resolve("b");
    protected static final Path NOT_MOUNTED = STORAGE.resolve("c");

    @SuppressWarnings("resource")
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withEnv("FREEPLM_DB_OWNER_PASSWORD", "owner-test")
            .withEnv("FREEPLM_DB_APP_PASSWORD", "app-test")
            .withCopyFileToContainer(MountableFile.forHostPath("db/init/01-roles.sh", 0755),
                    "/docker-entrypoint-initdb.d/01-roles.sh")
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

    static {
        POSTGRES.start();
    }

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected JsonMapper json;
    @Autowired
    protected TestUsers users;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("FREEPLM_DB_URL", () -> "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/freeplm");
        registry.add("FREEPLM_DB_OWNER_PASSWORD", () -> "owner-test");
        registry.add("FREEPLM_DB_APP_PASSWORD", () -> "app-test");
        registry.add("FREEPLM_STORAGE_PATHS", () -> STORAGE_A + "," + STORAGE_B + "," + NOT_MOUNTED);
        registry.add("FREEPLM_PROGRAM_HOSTS", ProgramServer::host);
        registry.add("FREEPLM_SECRET_KEY", () -> "test-program-key-0123456789-abcdef");
        registry.add("freeplm.program.poll-interval", () -> "100ms");
        registry.add("freeplm.program.retry-delay", () -> "200ms");
        registry.add("FREEPLM_JWT_SECRET", () -> "test-secret-0123456789-0123456789-abcdef");
        registry.add("FREEPLM_ADMIN_PASSWORD", () -> "initial-admin");
    }

    protected static String unique(String prefix) {
        return prefix + COUNTER.incrementAndGet();
    }

    /** 尚未登入的用戶端。 */
    protected ApiClient anonymous() {
        return new ApiClient(mvc, json);
    }

    /** 建立擁有指定角色的使用者並登入。 */
    protected ApiClient loginAs(String... roleCodes) {
        String username = users.create(unique("user"), roleCodes);
        ApiClient client = anonymous();
        assertThat(client.login(username, TestUsers.PASSWORD).status()).isEqualTo(200);
        return client;
    }
}
