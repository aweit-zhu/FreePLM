package com.freeplm.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.common.BusinessDate;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DocumentTest extends DocumentFixture {

    private static final LocalDate TODAY = BusinessDate.today();

    // ---- 建立與權限 ----

    @Test
    void createsDraftWithUniqueNumber() {
        JsonNode first = document(admin, createDocument("電路圖"));
        JsonNode second = created(controller.post("/api/documents", Map.of("type", "SPECIFICATION", "name", " 規格書 ")));
        assertThat(first.path("document").path("documentNumber").asString()).matches("DOC-\\d{4,}")
                .isNotEqualTo(second.path("document").path("documentNumber").asString());
        assertThat(second.path("revisions").path(0).path("name").asString()).isEqualTo("規格書");
        assertThat(second.path("revisions").path(0).path("rev").asString()).isEqualTo("A");
        assertThat(second.path("revisions").path(0).path("iterationNo").asInt()).isEqualTo(1);
        assertThat(second.path("checkout").path("denied").isNull()).isTrue();
    }

    @Test
    void requiresDocumentPermission() {
        long id = createDocument(name());
        for (ApiClient c : List.of(admin, lead, loginAs("VIEWER"))) {
            assertThat(c.post("/api/documents", Map.of("type", "OTHER", "name", "x")).status()).isEqualTo(403);
            assertThat(act(c, id, "checkout", null).status()).isEqualTo(403);
            assertThat(c.put("/api/documents/" + id + "/parts/" + createPart(name()), null).status()).isEqualTo(403);
            assertThat(document(c, id).path("canLink").asBoolean()).isFalse();
        }
        assertThat(engineer.post("/api/documents", Map.of("type", "OTHER", "name", " ")).status()).isEqualTo(400);
        assertThat(engineer.post("/api/documents", Map.of("type", "MANUAL", "name", "x")).status()).isEqualTo(400);
        assertThat(engineer.get("/api/documents/999999").status()).isEqualTo(404);
    }

    // ---- 檔案檢查 ----

    @Test
    void acceptsSupportedTypes() throws Exception {
        long id = createDocument(name());
        checkout(engineer, id);
        byte[] text = "ISO-10303-21;".getBytes(StandardCharsets.US_ASCII);
        Map<String, byte[]> files = Map.of("a.PDF", PDF, "b.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0},
                "c.jpg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0}, "d.dwg", "AC1032..".getBytes(StandardCharsets.US_ASCII),
                "e.dxf", text, "f.step", text, "g.stp", text, "h.docx", office("word/document.xml"),
                "i.xlsx", office("xl/workbook.xml"), "j.zip", office("x.txt"));
        files.forEach((name, content) -> assertThat(upload(engineer, id, name, content).status()).as(name).isEqualTo(200));
        assertThat(document(engineer, id).path("files")).hasSize(10);
    }

    @Test
    void rejectsUnsupportedDisguisedAndLargeFiles() throws Exception {
        long id = createDocument(name());
        checkout(engineer, id);
        long before = storedFiles();
        Response exe = upload(engineer, id, "setup.exe", new byte[] {'M', 'Z'});
        assertThat(exe.status()).isEqualTo(422);
        assertThat(exe.code()).isEqualTo("unsupported_type");
        assertThat(exe.body().path("detail").asString()).contains("PDF", "DWG", "STEP", "ZIP");
        assertThat(upload(engineer, id, "無副檔名", PDF).code()).isEqualTo("unsupported_type");
        byte[] program = {'M', 'Z', 1, 2, 3, 4, 5, 6, 7, 8};
        for (String name : List.of("a.pdf", "a.png", "a.jpg", "a.dwg", "a.docx", "a.xlsx", "a.zip")) {
            assertThat(upload(engineer, id, name, program).code()).as(name).isEqualTo("content_mismatch");
        }
        assertThat(upload(engineer, id, "a.docx", office("xl/workbook.xml")).code()).as("Excel 改名為 Word").isEqualTo("content_mismatch");
        assertThat(upload(engineer, id, "a.pdf", new byte[0]).code()).isEqualTo("empty_file");
        byte[] large = Arrays.copyOf(PDF, 50 * 1024 * 1024 + 1);
        Response tooLarge = upload(engineer, id, "a.pdf", large);
        assertThat(tooLarge.status()).isEqualTo(413);
        assertThat(tooLarge.body().path("detail").asString()).contains("50 MB");
        assertThat(storedFiles()).as("被拒絕的檔案不留在磁碟").isEqualTo(before);
        assertThat(document(engineer, id).path("files")).isEmpty();
        assertThat(upload(engineer, id, "a.pdf", Arrays.copyOf(PDF, 50 * 1024 * 1024)).status()).as("剛好 50 MB").isEqualTo(200);
    }

    @Test
    void keepsOnlyTheFileName() {
        long id = createDocument(name());
        checkout(engineer, id);
        assertThat(upload(engineer, id, "..\\..\\etc/pass\u0007wd.pdf", PDF).body().path("files").path(0).path("name").asString())
                .isEqualTo("passwd.pdf");
    }

    // ---- 出庫與版次 ----

    @Test
    void uploadRequiresOwnCheckout() {
        long id = createDocument(name());
        assertThat(upload(engineer, id, "a.pdf", PDF).code()).isEqualTo("not_checked_out");
        checkout(engineer, id);
        assertThat(upload(controller, id, "a.pdf", PDF).code()).isEqualTo("checked_out");
        assertThat(upload(engineer, id, "a.pdf", PDF).status()).isEqualTo(200);
        assertThat(engineer.upload("/api/documents/" + id + "/files?version=1", "b.pdf", PDF).code()).isEqualTo("stale_version");
    }

    @Test
    void changesAreVisibleOnlyAfterCheckin() {
        long id = createDocument("原名稱");
        checkout(engineer, id);
        long file = upload(engineer, id, "a.pdf", PDF).body().path("files").path(0).path("id").asLong();
        assertThat(saveDocument(engineer, id, Map.of("type", "OTHER", "name", "新名稱")).status()).isEqualTo(200);
        String uri = fileUri(latest(id), file) + "?confirmed=true";
        assertThat(document(controller, id).path("files")).isEmpty();
        assertThat(document(controller, id).path("content").path("name").asString()).isEqualTo("原名稱");
        assertThat(controller.get(uri).status()).as("他人不能下載未入庫的檔案").isEqualTo(404);
        assertThat(engineer.get(uri).status()).isEqualTo(200);
        checkin(engineer, id);
        JsonNode after = document(controller, id);
        assertThat(after.path("files")).hasSize(1);
        assertThat(after.path("content").path("name").asString()).isEqualTo("新名稱");
        assertThat(after.path("document").path("type").asString()).isEqualTo("OTHER");
        assertThat(after.path("revisions").path(0).path("iterationNo").asInt()).isEqualTo(2);
        assertThat(controller.get(uri).status()).isEqualTo(200);
    }

    @Test
    void cancelCompareAndRestoreFiles() {
        long id = documentWithFile("a.pdf");
        checkout(engineer, id);
        assertThat(removeFile(engineer, id, fileId(id, "a.pdf")).body().path("files")).isEmpty();
        assertThat(act(engineer, id, "cancel", null).status()).isEqualTo(204);
        assertThat(document(engineer, id).path("files")).hasSize(1);

        checkout(engineer, id);
        assertThat(upload(engineer, id, "A.PDF", PDF).code()).as("同名檔案").isEqualTo("duplicate_file");
        removeFile(engineer, id, fileId(id, "a.pdf"));
        upload(engineer, id, "a.pdf", "%PDF-1.7 changed".getBytes(StandardCharsets.US_ASCII));
        upload(engineer, id, "b.pdf", PDF);
        checkin(engineer, id);
        JsonNode iterations = engineer.get("/api/versions/DOCUMENT/iterations?subjectId=" + id).body();
        assertThat(iterations).hasSize(3);
        long second = iterations.path(1).path("id").asLong();
        JsonNode items = engineer.get("/api/versions/DOCUMENT/compare?left=" + second + "&right="
                + iterations.path(0).path("id").asLong()).body().path("comparison").path("items");
        assertThat(items.path(0).path("change").asString()).as("同名但內容不同").isEqualTo("CHANGED");
        assertThat(items.path(1).path("change").asString()).isEqualTo("ADDED");

        checkout(engineer, id);
        assertThat(act(engineer, id, "restore", Map.of("iterationId", second)).status()).isEqualTo(204);
        checkin(engineer, id);
        assertThat(document(admin, id).path("files")).hasSize(1);
        assertThat(document(admin, id).path("revisions").path(0).path("iterationNo").asInt()).isEqualTo(4);
    }

    @Test
    void releasedFilesCannotChange() {
        long id = documentWithFile("a.pdf");
        long revision = latest(id);
        long file = fileId(id, "a.pdf");
        releaseDocument(id, TODAY);
        for (Response r : List.of(removeFile(engineer, id, file), upload(engineer, id, "b.pdf", PDF),
                act(engineer, id, "checkout", null))) {
            assertThat(r.status()).isEqualTo(409);
            assertThat(r.code()).isEqualTo("revision_released");
            assertThat(r.body().path("detail").asString()).contains("Document Change");
        }
        for (String sql : List.of("DELETE FROM document_file WHERE document_revision_id = ?",
                "UPDATE document_file SET sort_order = 9 WHERE document_revision_id = ?")) {
            assertThatThrownBy(() -> jdbc.sql(sql).params(revision).update()).hasMessageContaining("已發行版次的檔案不能修改");
        }
        assertThatThrownBy(() -> jdbc.sql("UPDATE stored_file SET original_name = 'x' WHERE id = ?").params(file).update())
                .rootCause().hasMessageContaining("permission denied");

        // 改版後的草稿可以移除檔案，已發行版次不受影響
        reviseDocument(id, "B", 2);
        checkout(engineer, id);
        assertThat(saveDocument(engineer, id, Map.of("type", "OTHER")).code()).isEqualTo("type_fixed");
        assertThat(removeFile(engineer, id, file).status()).isEqualTo(200);
        checkin(engineer, id);
        assertThat(document(admin, id).path("files")).isEmpty();
        assertThat(admin.get("/api/documents/" + id + "?revisionId=" + revision).body().path("files")).hasSize(1);
        assertThat(engineer.get(fileUri(revision, file)).status()).isEqualTo(200);
    }

    @Test
    void customAttributesFollowTheRevision() {
        long attribute = created(admin.post("/api/settings/attributes",
                Map.of("target", "DOCUMENT", "label", unique("圖號"), "dataType", "TEXT", "required", false))).path("id").asLong();
        long id = createDocument(name());
        checkout(engineer, id);
        assertThat(saveDocument(engineer, id, Map.of("attributes", Map.of(attribute, "E-100"))).status()).isEqualTo(200);
        checkin(engineer, id);
        assertThat(document(admin, id).path("content").path("attributes").path(Long.toString(attribute)).asString()).isEqualTo("E-100");
        Response used = delete(admin, "/api/settings/attributes/" + attribute + "?version=1");
        assertThat(used.status()).as("使用中的屬性不能刪除").isEqualTo(409);
    }

    // ---- 關聯零件與團隊限制 ----

    @Test
    void linksPartsAndShowsCurrentRevision() {
        long part = createPart(name());
        long id = documentWithFile("a.pdf");
        String link = "/api/documents/" + id + "/parts/" + part;
        assertThat(controller.put(link, null).status()).isEqualTo(204);
        assertThat(controller.put(link, null).status()).as("重複關聯").isEqualTo(204);
        assertThat(document(admin, id).path("parts")).hasSize(1);
        JsonNode unreleased = admin.get("/api/parts/" + part + "/documents").body().path(0);
        assertThat(unreleased.path("currentRev").isNull()).isTrue();

        long revision = latest(id);
        releaseDocument(id, TODAY);
        reviseDocument(id, "B", 2);
        JsonNode current = admin.get("/api/parts/" + part + "/documents").body().path(0);
        assertThat(current.path("currentRev").asString()).isEqualTo("A");
        assertThat(current.path("currentRevisionId").asLong()).isEqualTo(revision);

        Response inUse = deletePart(engineer, part);
        assertThat(inUse.code()).isEqualTo("in_use");
        assertThat(inUse.body().path("detail").asString()).contains("DOC-");
        assertThat(delete(controller, link).status()).isEqualTo(204);
        assertThat(delete(controller, link).status()).isEqualTo(404);
        assertThat(deletePart(engineer, part).status()).isEqualTo(204);
        assertThat(admin.get("/api/parts/" + part + "/documents").status()).isEqualTo(404);
        List<String> actions = strings(admin.get("/api/audit-logs/subjects/DOCUMENT/" + id).body().path("items"), "action");
        assertThat(actions).containsOnlyOnce("CREATE").contains("UPDATE", "CHECKED_IN");
        assertThat(actions.stream().filter("UPDATE"::equals)).as("重複關聯不留紀錄").hasSize(2);
    }

    @Test
    void dedicatedPartsFollowTeamLimits() {
        long product = product(engineer);
        long dedicated = createPart(dedicatedBody(name(), product));
        long common = createPart(name());
        ApiClient outsider = loginAs("RD_ENGINEER");
        long id = createDocument(name());
        assertThat(outsider.put("/api/documents/" + id + "/parts/" + dedicated, null).code()).isEqualTo("not_in_team");
        assertThat(engineer.put("/api/documents/" + id + "/parts/" + dedicated, null).status()).isEqualTo(204);

        assertThat(act(outsider, id, "checkout", null).code()).isEqualTo("not_in_team");
        assertThat(document(outsider, id).path("checkout").path("denied").asString()).contains("團隊");
        assertThat(outsider.put("/api/documents/" + id + "/parts/" + common, null).code()).as("不能以加入共用零件繞過限制")
                .isEqualTo("not_in_team");
        assertThat(delete(outsider, "/api/documents/" + id + "/parts/" + dedicated).code()).isEqualTo("not_in_team");
        checkout(engineer, id);

        // 移出團隊前列出出庫中的專用文件
        JsonNode members = lead.get("/api/teams/PRODUCT/" + product + "/members").body().path("members");
        long member = StreamSupport.stream(members.spliterator(), false)
                .filter(m -> m.path("userId").asLong() == userId(engineer)).findFirst().orElseThrow().path("id").asLong();
        assertThat(lead.post("/api/teams/PRODUCT/" + product + "/members/" + member + "/leave", null).body().toString()).contains("文件 DOC-");
        assertThat(act(engineer, id, "cancel", null).status()).isEqualTo(204);

        assertThat(engineer.put("/api/documents/" + id + "/parts/" + common, null).status()).isEqualTo(204);
        checkout(outsider, id);
    }

    // ---- 查詢 ----

    @Test
    void filtersDocuments() {
        String tag = name();
        long product = product(engineer);
        long part = createPart(dedicatedBody(name(), product));
        long first = createDocument(tag + " 一");
        long second = createDocument(tag + " 二");
        engineer.put("/api/documents/" + first + "/parts/" + part, null);
        checkout(engineer, second);
        releaseDocument(first, TODAY);
        assertThat(found("keyword=" + tag)).containsExactly(second, first);
        assertThat(found("keyword=" + tag + "&partId=" + part)).containsExactly(first);
        assertThat(found("productId=" + product)).containsExactly(first);
        assertThat(found("keyword=" + tag + "&checkedOut=true")).containsExactly(second);
        assertThat(found("keyword=" + tag + "&state=CURRENT")).containsExactly(first);
        assertThat(found("keyword=" + tag + "&state=DRAFT")).containsExactly(second);
        assertThat(found("keyword=" + tag + "&type=OTHER")).isEmpty();
        String number = document(admin, first).path("document").path("documentNumber").asString();
        assertThat(found("keyword=" + number.replace("-", "").toLowerCase())).contains(first);
        jdbc.sql("UPDATE document SET obsolete_from = ? WHERE id = ?").params(TODAY, first).update();
        assertThat(found("keyword=" + tag + "&state=OBSOLETE")).containsExactly(first);
    }

    @Test
    void globalSearchFindsNumberNameAndFileName() {
        String tag = name().substring(0, 13);
        long id = createDocument("圖" + tag);
        checkout(engineer, id);
        upload(engineer, id, "outline-" + tag + ".pdf", PDF);
        assertThat(search("outline-" + tag)).as("未入庫的檔名").isEmpty();
        checkin(engineer, id);
        assertThat(search("outline-" + tag)).containsExactly(id);
        assertThat(search("圖" + tag)).containsExactly(id);
        assertThat(search(document(admin, id).path("document").path("documentNumber").asString())).contains(id);
    }

    // ---- 下載與預覽 ----

    @Test
    void downloadRequiresLoginAndIsAudited() {
        long id = documentWithFile("圖 1.pdf");
        long revision = latest(id);
        String uri = fileUri(revision, fileId(id, "圖 1.pdf"));
        releaseDocument(id, TODAY);
        assertThat(anonymous().get(uri).status()).isEqualTo(401);
        Response r = loginAs("VIEWER").get(uri);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.raw().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(r.raw().getHeader("Content-Disposition")).startsWith("attachment").contains("%E5%9C%96%201.pdf");
        assertThat(r.raw().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        JsonNode entry = admin.get("/api/audit-logs/subjects/DOCUMENT/" + id).body().path("items").path(0);
        assertThat(entry.path("action").asString()).isEqualTo("FILE_DOWNLOADED");
        assertThat(entry.path("subjectLabel").asString()).startsWith("DOC-");
        assertThat(entry.path("afterData").path("version").asString()).isEqualTo("A");
        assertThat(entry.path("afterData").path("fileName").asString()).isEqualTo("圖 1.pdf");
    }

    @Test
    void onlyPdfAndImagesAreInline() {
        long id = documentWithFile("a.pdf");
        checkout(engineer, id);
        upload(engineer, id, "a.dwg", "AC1032..".getBytes(StandardCharsets.US_ASCII));
        checkin(engineer, id);
        Response pdf = engineer.get(fileUri(latest(id), fileId(id, "a.pdf")) + "?preview=true");
        assertThat(pdf.status()).isEqualTo(200);
        assertThat(pdf.raw().getContentType()).isEqualTo("application/pdf");
        assertThat(pdf.raw().getHeader("Content-Disposition")).startsWith("inline");
        String dwg = fileUri(latest(id), fileId(id, "a.dwg"));
        assertThat(engineer.get(dwg + "?preview=true").code()).isEqualTo("not_previewable");
        Response download = engineer.get(dwg + "?confirmed=true");
        assertThat(download.raw().getContentType()).isEqualTo("application/octet-stream");
        assertThat(download.raw().getHeader("Content-Disposition")).startsWith("attachment");
        List<String> actions = strings(admin.get("/api/audit-logs/subjects/DOCUMENT/" + id).body().path("items"), "action");
        assertThat(actions.subList(0, 2)).as("被拒絕的預覽不留紀錄").containsExactly("FILE_DOWNLOADED", "FILE_PREVIEWED");
    }

    @Test
    void warnsBeforeDownloadingOtherRevisions() {
        long id = documentWithFile("a.pdf");
        long file = fileId(id, "a.pdf");
        long a = latest(id);
        assertThat(engineer.get(fileUri(a, file)).body().path("detail").asString()).contains("尚未發行");
        releaseDocument(id, TODAY.minusDays(5));
        assertThat(engineer.get(fileUri(a, file)).status()).isEqualTo(200);
        long b = reviseDocument(id, "B", 2);
        releaseDocument(id, TODAY.plusDays(1));
        assertThat(engineer.get(fileUri(a, file)).status()).as("B 版生效前 A 版仍是現行").isEqualTo(200);
        assertThat(engineer.get(fileUri(b, file)).body().path("detail").asString()).contains("尚未生效");
        reviseDocument(id, "C", 3);
        assertThat(engineer.get(fileUri(b, 999999)).status()).isEqualTo(404);
        jdbc.sql("UPDATE document SET obsolete_from = ? WHERE id = ?").params(TODAY, id).update();
        Response obsolete = engineer.get(fileUri(a, file));
        assertThat(obsolete.code()).isEqualTo("not_current");
        assertThat(obsolete.body().path("detail").asString()).contains("停用");
        assertThat(engineer.get(fileUri(a, file) + "?confirmed=true").status()).isEqualTo(200);

        long other = documentWithFile("a.pdf");
        long old = latest(other);
        releaseDocument(other, TODAY.minusDays(5));
        reviseDocument(other, "B", 2);
        releaseDocument(other, TODAY);
        assertThat(engineer.get(fileUri(old, fileId(other, "a.pdf"))).body().path("detail").asString()).contains("已被新版取代");
    }

    // ---- 共用 ----

    private List<Long> found(String query) {
        Response r = admin.get("/api/documents?" + query);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.body().path("total").asInt()).isEqualTo(r.body().path("items").size());
        return StreamSupport.stream(r.body().path("items").spliterator(), false).map(i -> i.path("id").asLong()).toList();
    }

    private List<Long> search(String keyword) {
        return StreamSupport.stream(admin.get("/api/search?type=DOCUMENT&q=" + java.net.URLEncoder.encode(keyword, StandardCharsets.UTF_8))
                .body().path("items").spliterator(), false).map(i -> i.path("objectId").asLong()).toList();
    }

    private static List<String> strings(JsonNode items, String field) {
        return StreamSupport.stream(items.spliterator(), false).map(i -> i.path(field).asString()).toList();
    }

    private static long storedFiles() throws Exception {
        try (var files = Files.walk(STORAGE)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    private static byte[] office(String entry) throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(out)) {
            for (String name : List.of("[Content_Types].xml", entry)) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(1);
            }
        }
        return out.toByteArray();
    }
}
