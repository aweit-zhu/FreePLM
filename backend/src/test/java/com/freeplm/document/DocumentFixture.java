package com.freeplm.document;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.part.PartFixture;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/** 文件測試共用的操作。 */
public abstract class DocumentFixture extends PartFixture {

    protected static final byte[] PDF = "%PDF-1.7 content".getBytes(StandardCharsets.US_ASCII);

    protected ApiClient controller;

    @BeforeEach
    void setUpDocument() {
        controller = loginAs("DOC_CONTROL");
    }

    protected long createDocument(String name) {
        return created(engineer.post("/api/documents", Map.of("type", "DRAWING", "name", name)))
                .path("document").path("id").asLong();
    }

    protected JsonNode document(ApiClient by, long id) {
        Response r = by.get("/api/documents/" + id);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    protected long latest(long id) {
        return document(admin, id).path("revisions").path(0).path("id").asLong();
    }

    protected Response act(ApiClient by, long id, String action, Object body) {
        return by.post("/api/versions/DOCUMENT/" + latest(id) + "/" + action, body);
    }

    protected void checkout(ApiClient by, long id) {
        assertThat(act(by, id, "checkout", null).status()).isEqualTo(204);
    }

    protected void checkin(ApiClient by, long id) {
        Response r = act(by, id, "checkin", Map.of());
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
    }

    protected Response upload(ApiClient by, long id, String fileName, byte[] content) {
        return by.upload("/api/documents/" + id + "/files?version=" + version(by, id), fileName, content);
    }

    protected Response removeFile(ApiClient by, long id, long fileId) {
        return delete(by, "/api/documents/" + id + "/files/" + fileId + "?version=" + version(by, id));
    }

    protected Response saveDocument(ApiClient by, long id, Map<String, Object> changes) {
        Map<String, Object> body = new HashMap<>(Map.of("type", "DRAWING", "name", "名稱", "version", version(by, id)));
        body.putAll(changes);
        return by.put("/api/documents/" + id + "/working-copy", body);
    }

    private int version(ApiClient by, long id) {
        return document(by, id).path("checkout").path("version").asInt(0);
    }

    /** 建立文件並入庫一個 PDF，回傳文件編號。 */
    protected long documentWithFile(String fileName) {
        long id = createDocument(name());
        checkout(engineer, id);
        Response r = upload(engineer, id, fileName, PDF);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        checkin(engineer, id);
        return id;
    }

    protected long fileId(long documentId, String fileName) {
        return StreamSupport.stream(document(admin, documentId).path("files").spliterator(), false)
                .filter(f -> f.path("name").asString().equals(fileName)).findFirst().orElseThrow().path("id").asLong();
    }

    protected static String fileUri(long revisionId, long fileId) {
        return "/api/document-revisions/" + revisionId + "/files/" + fileId;
    }

    // 發行由變更單據執行，尚未實作；以下直接改變資料庫的狀態

    protected void releaseDocument(long id, LocalDate from) {
        assertThat(jdbc.sql("UPDATE document_revision SET status = 'RELEASED', effective_from = ? WHERE document_id = ? "
                + "AND status <> 'RELEASED'").params(from, id).update()).isEqualTo(1);
    }

    /** 複製前一版的內容與檔案關聯，建立下一版草稿。 */
    protected long reviseDocument(long id, String rev, int seq) {
        long revision = jdbc.sql("INSERT INTO document_revision (document_id, rev, rev_seq, name) "
                + "SELECT document_id, ?, ?, name FROM document_revision WHERE document_id = ? AND rev_seq = ? RETURNING id")
                .params(rev, seq, id, seq - 1).query(Long.class).single();
        jdbc.sql("INSERT INTO document_file SELECT ?, f.stored_file_id, f.sort_order FROM document_file f "
                + "JOIN document_revision r ON r.id = f.document_revision_id WHERE r.document_id = ? AND r.rev_seq = ?")
                .params(revision, id, seq - 1).update();
        return revision;
    }
}
