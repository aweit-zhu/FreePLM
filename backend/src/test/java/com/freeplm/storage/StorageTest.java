package com.freeplm.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.freeplm.ApiClient.Response;
import com.freeplm.document.DocumentFixture;
import com.freeplm.storage.FileStorage.Space;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

class StorageTest extends DocumentFixture {

    private static final String URI = "/api/settings/storage-locations";
    private static final long GB = 1L << 30;

    @MockitoSpyBean
    private DiskSpace disk;
    @Autowired
    private StorageMonitor monitor;
    private long original;

    @BeforeEach
    void roomyDisk() throws IOException {
        usage(10);
        original = location("預設位置").path("id").asLong();
    }

    /** 恢復預設位置，其他測試也使用它。 */
    @AfterEach
    void restore() throws IOException {
        if (Files.exists(STORAGE.resolve("offline"))) {
            Files.move(STORAGE.resolve("offline"), STORAGE_B);
        }
        admin.post(URI + "/" + original + "/current", null);
        update(location("預設位置"), Map.of("warnPercent", 80));
        usage(10);
        monitor.checkAll();
    }

    @Test
    void switchingKeepsOldFilesAvailable() throws IOException {
        long old = documentWithFile("old.pdf");
        long b = addLocationB();
        long filesInB = files(STORAGE_B);
        assertThat(location("位置 B").path("current").asBoolean()).as("新增後仍使用原本的存放處").isFalse();
        assertThat(admin.post(URI + "/" + b + "/current", null).status()).isEqualTo(204);
        long filesInA = files(STORAGE_A);
        long added = documentWithFile("new.pdf");
        assertThat(files(STORAGE_A)).isEqualTo(filesInA);
        assertThat(files(STORAGE_B)).isEqualTo(filesInB + 1);
        assertThat(download(old, "old.pdf").status()).isEqualTo(200);
        assertThat(download(added, "new.pdf").status()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT count(*) FROM storage_location WHERE is_current").query(Long.class).single()).isEqualTo(1);

        Response inUse = delete(admin, URI + "/" + original + "?version=" + location("預設位置").path("version").asInt());
        assertThat(inUse.code()).as("仍有檔案的位置").isEqualTo("in_use");
        assertThat(delete(admin, URI + "/" + b + "?version=" + location("位置 B").path("version").asInt()).code()).isEqualTo("is_current");
    }

    @Test
    void offlineLocationAffectsOnlyItsFiles() throws IOException {
        long inA = documentWithFile("a.pdf");
        long b = addLocationB();
        admin.post(URI + "/" + b + "/current", null);
        long inB = documentWithFile("b.pdf");
        long revision = latest(inB);
        Files.move(STORAGE_B, STORAGE.resolve("offline"));

        Response offline = download(inB, "b.pdf");
        assertThat(offline.status()).isEqualTo(503);
        assertThat(offline.body().path("detail").asString()).contains("位置 B", "暫時不能下載");
        assertThat(document(admin, inB).path("files").path(0).path("available").asBoolean()).isFalse();
        assertThat(download(inA, "a.pdf").status()).isEqualTo(200);
        assertThat(location("位置 B").path("available").asBoolean()).isFalse();
        assertThat(location("預設位置").path("available").asBoolean()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'FILE_DOWNLOADED' AND subject_id = ?")
                .params(inB).query(Long.class).single()).as("沒有取得檔案就不記錄下載").isZero();
        checkout(engineer, inA);
        assertThat(upload(engineer, inA, "c.pdf", PDF).status()).isEqualTo(503);

        // 硬碟未掛載時只剩空的資料夾，不可當成可用的位置寫入
        Files.createDirectories(STORAGE_B);
        assertThat(upload(engineer, inA, "c.pdf", PDF).status()).isEqualTo(503);
        assertThat(files(STORAGE_B)).isZero();
        Files.delete(STORAGE_B);
        Files.move(STORAGE.resolve("offline"), STORAGE_B);
        assertThat(engineer.get(fileUri(revision, fileId(inB, "b.pdf")) + "?confirmed=true").status()).isEqualTo(200);
    }

    @Test
    void onlyApprovedPathsCanBeAdded() {
        for (String path : new String[] {STORAGE.toString(), STORAGE_B + "/../../x", "C:\\Windows", "/etc"}) {
            assertThat(add("未核准", path).code()).as(path).isEqualTo("path_not_approved");
        }
        assertThat(add("未掛載", NOT_MOUNTED.toString()).code()).isEqualTo("path_unavailable");
        assertThat(add("重複", STORAGE_A.toString()).code()).isEqualTo("path_in_use");
        assertThat(engineer.get(URI).status()).isEqualTo(403);
        assertThat(engineer.post(URI, Map.of("name", "x", "path", STORAGE_B.toString(), "warnPercent", 80)).status()).isEqualTo(403);
    }

    @Test
    void validatesStatusChanges() throws IOException {
        long b = addLocationB();
        assertThat(update(location("預設位置"), Map.of("status", "READ_ONLY")).code()).isEqualTo("is_current");
        assertThat(update(location("位置 B"), Map.of("status", "READ_ONLY")).status()).isEqualTo(204);
        assertThat(admin.post(URI + "/" + b + "/current", null).code()).isEqualTo("not_writable");
        assertThat(update(location("位置 B"), Map.of("name", "預設位置")).code()).isEqualTo("duplicate_name");
        assertThat(update(location("位置 B"), Map.of("warnPercent", 0)).status()).isEqualTo(400);
        assertThat(update(location("位置 B"), Map.of("version", 0)).code()).isEqualTo("stale_version");
        assertThat(update(location("位置 B"), Map.of("status", "WRITABLE")).status()).isEqualTo(204);
    }

    @Test
    void fullDiskLeavesNothingBehind() throws IOException {
        long id = createDocument(name());
        checkout(engineer, id);
        assertThat(saveDocument(engineer, id, Map.of("name", "已儲存的修改")).status()).isEqualTo(200);
        long before = files(STORAGE_A);
        doReturn(new Space(GB, PDF.length - 1)).when(disk).of(any());
        Response r = upload(engineer, id, "a.pdf", PDF);
        assertThat(r.status()).isEqualTo(507);
        assertThat(r.body().path("detail").asString()).contains("儲存空間不足");
        assertThat(files(STORAGE_A)).isEqualTo(before);
        JsonNode after = document(engineer, id);
        assertThat(after.path("files")).isEmpty();
        assertThat(after.path("content").path("name").asString()).isEqualTo("已儲存的修改");
        assertThat(after.path("checkout").path("mine").asBoolean()).isTrue();
        usage(10);
        assertThat(upload(engineer, id, "a.pdf", PDF).status()).isEqualTo(200);
    }

    @Test
    void failedWriteAndRollbackRemoveTheFile() throws IOException {
        long id = documentWithFile("a.pdf");
        checkout(engineer, id);
        long before = files(STORAGE_A);
        assertThat(upload(engineer, id, "a.pdf", PDF).code()).as("寫入後才發現重複").isEqualTo("duplicate_file");
        assertThat(files(STORAGE_A)).isEqualTo(before);
        doThrow(new IOException("測試")).when(disk).of(any());
        assertThat(upload(engineer, id, "b.pdf", PDF).status()).isEqualTo(503);
        assertThat(files(STORAGE_A)).isEqualTo(before);
    }

    @Test
    void warnsAdministratorsOnce() throws IOException {
        monitor.checkAll();
        long start = notifications();
        usage(79);
        monitor.checkAll();
        assertThat(notifications()).isEqualTo(start);
        usage(80);
        monitor.checkAll();
        assertThat(notifications()).isEqualTo(start + 1);
        usage(85);
        monitor.checkAll();
        documentWithFile("a.pdf");
        assertThat(notifications()).as("回到比例以下之前不重複通知").isEqualTo(start + 1);
        usage(79);
        monitor.checkAll();
        usage(81);
        documentWithFile("a.pdf");
        assertThat(notifications()).as("上傳後立即檢查").isEqualTo(start + 2);
        assertThat(jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = ?").params(userId(engineer))
                .query(Long.class).single()).as("只通知可維護儲存位置的人").isZero();
        assertThat(location("預設位置").path("nearlyFull").asBoolean()).isTrue();
        assertThat(location("預設位置").path("usedBytes").asLong() * 100 / location("預設位置").path("totalBytes").asLong()).isEqualTo(81);
    }

    // ---- 共用 ----

    private void usage(int percent) throws IOException {
        doReturn(new Space(100 * GB, (100 - percent) * GB)).when(disk).of(any());
    }

    private long notifications() {
        return jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = ? AND subject_id = ? AND type = 'STORAGE_NEARLY_FULL'")
                .params(userId(admin), original).query(Long.class).single();
    }

    private long addLocationB() throws IOException {
        Files.createDirectories(STORAGE_B);
        if (location("位置 B").isMissingNode()) {
            assertThat(add("位置 B", STORAGE_B.toString()).status()).isEqualTo(204);
        }
        return location("位置 B").path("id").asLong();
    }

    private Response add(String name, String path) {
        return admin.post(URI, Map.of("name", name, "path", path, "warnPercent", 80));
    }

    private Response update(JsonNode location, Map<String, Object> changes) {
        Map<String, Object> body = new HashMap<>(Map.of("name", location.path("name").asString(), "status",
                location.path("status").asString(), "warnPercent", location.path("warnPercent").asInt(), "version",
                location.path("version").asInt()));
        body.putAll(changes);
        return admin.put(URI + "/" + location.path("id").asLong(), body);
    }

    private JsonNode location(String name) {
        return StreamSupport.stream(admin.get(URI).body().path("locations").spliterator(), false)
                .filter(l -> l.path("name").asString().equals(name)).findFirst().orElse(json.missingNode());
    }

    private Response download(long documentId, String fileName) {
        return engineer.get(fileUri(latest(documentId), fileId(documentId, fileName)) + "?confirmed=true");
    }

    /** 不含標記檔。 */
    private static long files(Path root) throws IOException {
        try (var files = Files.walk(root)) {
            return files.filter(f -> Files.isRegularFile(f) && !f.getFileName().toString().startsWith(".")).count();
        }
    }
}
