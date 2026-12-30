package com.freeplm.form;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FormTest extends FormFixture {

    private static final byte[] PDF = "%PDF-1.7 content".getBytes(StandardCharsets.US_ASCII);

    // ---- 建立與屬性 ----

    @Test
    void createsDraftForResponsibleTeam() {
        long type = publishedType();
        JsonNode created = created(create(engineer, type, Map.of()));
        assertThat(created.path("form").path("stateCode").asString()).isEqualTo("DRAFT");
        assertThat(created.path("form").path("productId").asLong()).isEqualTo(productId);
        assertThat(created.path("canEdit").asBoolean()).isTrue();

        Response none = engineer.post("/api/forms", Map.of("typeId", type, "title", "x"));
        assertThat(none.code()).isEqualTo("team_required");
        assertThat(errorFields(none)).containsExactly("team");
        long project = project();
        assertThat(engineer.post("/api/forms", Map.of("typeId", type, "title", "x", "productId", productId, "projectId", project)).code())
                .isEqualTo("team_required");
        assertThat(engineer.post("/api/forms", Map.of("typeId", type, "title", "x", "productId", 999999)).code()).isEqualTo("product_not_found");
        assertThat(engineer.post("/api/forms", Map.of("typeId", type, "title", " ", "productId", productId)).status()).isEqualTo(400);
        assertThat(engineer.get("/api/forms/999999").status()).isEqualTo(404);
    }

    private long project() {
        return created(lead.post("/api/projects", Map.of("code", unique("PJ-"), "name", "專案", "startDate", "2026-01-01", "endDate",
                "2026-12-31", "productIds", List.of(productId), "managerId", userId(lead)))).path("project").path("id").asLong();
    }

    @Test
    void closedProjectsCannotTakeNewForms() {
        long type = publishedType();
        long project = project();
        Map<String, Object> body = Map.of("typeId", type, "title", "x", "projectId", project);
        long id = created(engineer.post("/api/forms", body)).path("form").path("id").asLong();
        for (String state : List.of("CLOSED", "CANCELLED")) {
            jdbc.sql("UPDATE project SET run_state = ? WHERE id = ?").params(state, project).update();
            assertThat(engineer.post("/api/forms", body).code()).isEqualTo("project_closed");
        }
        Map<String, Object> same = new HashMap<>(Map.of("title", "改標題", "projectId", project, "version", 1));
        assertThat(engineer.put("/api/forms/" + id, same).status()).as("既有單據維持原專案").isEqualTo(200);
        jdbc.sql("UPDATE project SET run_state = 'PAUSED' WHERE id = ?").param(project).update();
        assertThat(engineer.post("/api/forms", body).status()).as("暫停中的專案可以選用").isEqualTo(201);
    }

    @Test
    void validatesEveryAttributeType() {
        long type = publishedType(field("文字", "TEXT", "OPTIONAL", Map.of("maxLength", 5)), field("長文字", "LONG_TEXT"),
                field("數字", "NUMBER", "OPTIONAL", Map.of("min", 1, "max", 10.5)), field("日期", "DATE"),
                field("選單", "SELECT", "OPTIONAL", Map.of("choices", List.of("甲", "乙"))), field("人員", "PERSON"),
                field("零件", "PART"), field("BOM", "BOM"), field("文件", "DOCUMENT"), field("產品", "PRODUCT"),
                field("專案", "PROJECT"), field("單據", "FORM"));
        Map<String, Object> made = partBody(name());
        made.put("source", "MAKE");
        long part = createPart(made);
        long bom = created(engineer.post("/api/parts/" + part + "/bom", null)).path("bom").path("id").asLong();
        long document = created(engineer.post("/api/documents", Map.of("type", "DRAWING", "name", "圖面"))).path("document").path("id").asLong();
        long other = createForm(type);
        Map<String, String> good = new HashMap<>();
        Map.of("文字", "12345", "長文字", "第一行\n第二行", "數字", "10.50", "日期", "2027-01-31", "選單", "乙").forEach((k, v) -> good.put(key(type, k), v));
        Map.of("人員", userId(lead), "零件", part, "BOM", bom, "文件", document, "產品", productId, "專案", project(), "單據", other)
                .forEach((k, v) -> good.put(key(type, k), v.toString()));
        JsonNode created = created(create(engineer, type, good));
        JsonNode values = created.path("values");
        assertThat(values).hasSize(12);
        assertThat(values.path(key(type, "數字")).path("value").asString()).isEqualTo("10.5");
        assertThat(values.path(key(type, "文件")).path("text").asString()).startsWith("DOC-").endsWith("圖面");
        assertThat(values.path(key(type, "單據")).path("text").asString()).endsWith("標題");
        assertThat(values.path(key(type, "BOM")).path("text").asString()).startsWith(categoryCode);

        Map<String, String> bad = new HashMap<>();
        Map.of("文字", "123456", "數字", "0.5", "日期", "2027-02-30", "選單", "丙", "人員", "999999", "零件", "x", "BOM", "999999", "文件", "999999")
                .forEach((k, v) -> bad.put(key(type, k), v));
        Response r = create(engineer, type, bad);
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactlyInAnyOrderElementsOf(bad.keySet().stream().map(k -> "attributes." + k).toList());
        assertThat(create(engineer, type, Map.of("nope", "1")).code()).isEqualTo("unknown_field");

        long id = created.path("form").path("id").asLong();
        assertThat(update(engineer, id, Map.of("attributes", Map.of(key(type, "文字"), ""))).body().path("values")).as("空白代表清除").hasSize(11);
    }

    // ---- 送簽、切換與動作 ----

    @Test
    void requiredAtSubmitAllowsDraft() {
        long type = publishedType(field("原因", "LONG_TEXT", "SUBMIT", Map.of()), field("報告", "ATTACHMENT", "SUBMIT", Map.of()),
                field("備註", "TEXT"));
        long id = createForm(type);
        assertThatThrownBy(() -> fire(id, FormEvent.SUBMIT)).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errors())
                .extracting(ApiException.FieldError::field)
                .containsExactly("attributes." + key(type, "原因"), "attributes." + key(type, "報告")));
        assertThat(state(id)).isEqualTo("DRAFT");
        assertThat(update(engineer, id, Map.of("attributes", Map.of(key(type, "原因"), "說明"))).status()).isEqualTo(200);
        assertThat(upload(engineer, id, null, "一般.pdf").status()).isEqualTo(200);
        assertThatThrownBy(() -> fire(id, FormEvent.SUBMIT)).as("一般附件不算附件屬性").isInstanceOf(ApiException.class);
        assertThat(upload(engineer, id, key(type, "報告"), "報告.pdf").status()).isEqualTo(200);
        fire(id, FormEvent.SUBMIT);
        assertThat(state(id)).isEqualTo("IN_REVIEW");
    }

    @Test
    void failedActionRollsBackEverything() {
        long type = newType().path("id").asLong();
        configure(type, c -> items(c, "actions").addAll(List.of(
                Map.of("event", "SUBMIT", "handler", TestAction.CODE, "settings", Map.of("note", "送簽")),
                Map.of("event", "APPROVE", "handler", TestAction.CODE, "settings", Map.of("note", "第一個")),
                Map.of("event", "APPROVE", "handler", TestAction.CODE, "settings", Map.of("note", "第二個", "fail", true)))));
        long id = createForm(type);
        fire(id, FormEvent.SUBMIT);
        assertThat(comments(id)).containsExactly("送簽");
        assertThatThrownBy(() -> fire(id, FormEvent.APPROVE)).isInstanceOf(ApiException.class).hasMessage("動作失敗");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        assertThat(comments(id)).containsExactly("送簽");
        assertThat(form(admin, id).path("form").path("closedAt").isNull()).isTrue();
    }

    @Test
    void closeActionsRunWhenCompleted() {
        long type = newType().path("id").asLong();
        configure(type, c -> items(c, "actions").addAll(List.of(
                Map.of("event", "CLOSE", "handler", TestAction.CODE, "settings", Map.of("note", "結案")),
                Map.of("event", "RETURN", "handler", TestAction.CODE, "settings", Map.of("note", "退回")))));
        long id = createForm(type);
        fire(id, FormEvent.SUBMIT);
        fire(id, FormEvent.RETURN);
        assertThat(state(id)).isEqualTo("DRAFT");
        fire(id, FormEvent.SUBMIT);
        fire(id, FormEvent.APPROVE);
        assertThat(comments(id)).containsExactly("退回", "結案");
        assertThat(form(admin, id).path("form").path("closedAt").isNull()).isFalse();
        for (FormEvent e : List.of(FormEvent.SUBMIT, FormEvent.APPROVE, FormEvent.CANCEL)) {
            assertThatThrownBy(() -> fire(id, e)).hasMessageContaining("已核准");
        }
        assertThat(state(id)).isEqualTo("APPROVED");
    }

    @Test
    void manualTransitionNeedsTeamRole() {
        long type = newType().path("id").asLong();
        long role = jdbc.sql("SELECT id FROM team_role WHERE code = 'QA_REP'").query(Long.class).single();
        configure(type, c -> {
            items(c, "states").add(Map.of("code", "RUNNING", "label", "處理中", "category", "IN_PROGRESS"));
            items(c, "transitions").removeIf(t -> t.get("event").equals("APPROVE"));
            items(c, "transitions").addAll(List.of(Map.of("from", "IN_REVIEW", "to", "RUNNING", "event", "APPROVE"),
                    Map.of("from", "RUNNING", "to", "APPROVED", "event", "MANUAL", "teamRoleId", role)));
        });
        ApiClient qa = loginAs("QA");
        assertThat(lead.post("/api/teams/PRODUCT/" + productId + "/members", Map.of("userId", userId(qa), "teamRoleId", role)).status()).isEqualTo(201);
        long id = createForm(type);
        String uri = "/api/forms/" + id + "/state";
        assertThat(qa.post(uri, Map.of("state", "APPROVED")).code()).as("草稿沒有這個切換").isEqualTo("invalid_transition");
        fire(id, FormEvent.SUBMIT);
        fire(id, FormEvent.APPROVE);
        assertThat(form(qa, id).path("manualStates").path(0).path("label").asString()).isEqualTo("已核准");
        assertThat(form(engineer, id).path("manualStates")).isEmpty();
        assertThat(engineer.post(uri, Map.of("state", "APPROVED")).code()).isEqualTo("team_role_required");
        assertThat(qa.post(uri, Map.of("state", "REJECTED")).code()).isEqualTo("invalid_transition");
        assertThat(state(id)).isEqualTo("RUNNING");
        assertThat(qa.post(uri, Map.of("state", "APPROVED")).body().path("form").path("stateCode").asString()).isEqualTo("APPROVED");
    }

    // ---- 編輯、取消與移交 ----

    @Test
    void onlyOwnerEditsDraft() {
        long id = createForm(publishedType());
        assertThat(update(admin, id, Map.of()).code()).isEqualTo("not_owner");
        assertThat(form(admin, id).path("canEdit").asBoolean()).isFalse();
        assertThat(update(engineer, id, Map.of("title", "新標題")).body().path("form").path("title").asString()).isEqualTo("新標題");
        assertThat(update(engineer, id, Map.of("version", 1)).code()).isEqualTo("stale_version");
        long file = upload(engineer, id, null, "a.pdf").body().path(0).path("file").path("id").asLong();
        fire(id, FormEvent.SUBMIT);
        Response r = update(engineer, id, Map.of());
        assertThat(r.code()).isEqualTo("not_editable");
        assertThat(r.body().path("detail").asString()).contains("簽核中", "撤回");
        assertThat(upload(engineer, id, null, "b.pdf").code()).isEqualTo("not_editable");
        assertThat(delete(engineer, "/api/forms/" + id + "/attachments/" + file).code()).isEqualTo("not_editable");
        assertThat(form(engineer, id).path("canEdit").asBoolean()).isFalse();
    }

    @Test
    void cancelRequiresReason() {
        long id = createForm(publishedType());
        String uri = "/api/forms/" + id + "/cancel";
        assertThat(engineer.post(uri, Map.of("reason", " ")).status()).isEqualTo(400);
        assertThat(admin.post(uri, Map.of("reason", "x")).code()).isEqualTo("not_owner");
        JsonNode cancelled = engineer.post(uri, Map.of("reason", "重複開單")).body();
        assertThat(cancelled.path("form").path("category").asString()).isEqualTo("TERMINATED");
        assertThat(cancelled.path("form").path("cancelReason").asString()).isEqualTo("重複開單");
        assertThat(cancelled.path("canCancel").asBoolean()).isFalse();
        assertThat(engineer.post(uri, Map.of("reason", "x")).code()).isEqualTo("invalid_transition");
        assertThat(update(engineer, id, Map.of()).code()).isEqualTo("not_editable");
    }

    @Test
    void transfersFormOfDeactivatedOwner() {
        ApiClient leaver = loginAs("RD_ENGINEER");
        long type = publishedType();
        JsonNode mine = created(create(leaver, type, Map.of())).path("form");
        long id = mine.path("id").asLong();
        long closed = created(create(leaver, type, Map.of())).path("form").path("id").asLong();
        assertThat(leaver.post("/api/forms/" + closed + "/cancel", Map.of("reason", "x")).status()).isEqualTo(200);
        long leaverId = userId(leaver);
        Response deactivated = admin.post("/api/settings/users/" + leaverId + "/deactivate", Map.of("version", 1));
        assertThat(deactivated.status()).as("%s", deactivated.body()).isEqualTo(200);
        assertThat(deactivated.body().path("unfinishedWork").valueStream().map(w -> w.path("kind").asString() + w.path("label").asString()))
                .singleElement().asString().startsWith("進行中單據" + mine.path("formNumber").asString());

        String uri = "/api/forms/" + id + "/transfer";
        long target = userId(engineer);
        assertThat(engineer.post(uri, Map.of("userId", target, "reason", "離職")).status()).isEqualTo(403);
        assertThat(admin.post(uri, Map.of("userId", target, "reason", "")).status()).isEqualTo(400);
        assertThat(admin.post(uri, Map.of("userId", userId(loginAs("VIEWER")), "reason", "離職")).code()).isEqualTo("permission_required");
        assertThat(admin.post(uri, Map.of("userId", leaverId, "reason", "離職")).code()).isEqualTo("user_unavailable");
        assertThat(admin.post(uri, Map.of("userId", target, "reason", "離職")).status()).isEqualTo(200);
        assertThat(admin.post(uri, Map.of("userId", target, "reason", "離職")).code()).isEqualTo("same_owner");
        assertThat(admin.post("/api/forms/" + closed + "/transfer", Map.of("userId", target, "reason", "離職")).code()).isEqualTo("form_closed");
        assertThat(update(engineer, id, Map.of("title", "接手")).status()).isEqualTo(200);

        JsonNode log = engineer.get("/api/audit-logs/subjects/FORM/" + id).body().path("items").valueStream()
                .filter(e -> e.path("action").asString().equals("FORM_TRANSFERRED")).findFirst().orElseThrow();
        assertThat(log.path("reason").asString()).isEqualTo("離職");
        assertThat(log.path("beforeData").path("owner").asString()).isNotEqualTo(log.path("afterData").path("owner").asString());
    }

    // ---- 附件、留言、清單與搜尋 ----

    private Response upload(ApiClient by, long id, String fieldKey, String name) {
        return by.upload("/api/forms/" + id + "/attachments" + (fieldKey == null ? "" : "?fieldKey=" + fieldKey), name, PDF);
    }

    @Test
    void attachmentsFollowFileRules() {
        long type = publishedType(field("文字", "TEXT"));
        long id = createForm(type);
        assertThat(upload(admin, id, null, "a.pdf").code()).isEqualTo("not_owner");
        assertThat(upload(engineer, id, null, "a.exe").code()).isEqualTo("unsupported_type");
        assertThat(upload(engineer, id, key(type, "文字"), "a.pdf").code()).isEqualTo("unknown_field");
        String name = name() + ".pdf";
        long file = upload(engineer, id, null, name).body().path(0).path("file").path("id").asLong();
        String uri = "/api/forms/" + id + "/attachments/" + file;
        Response download = admin.get(uri);
        assertThat(download.raw().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(download.raw().getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(admin.get(uri + "?preview=true").raw().getHeader("Content-Disposition")).startsWith("inline");
        assertThat(anonymous().get(uri).status()).isEqualTo(401);
        assertThat(engineer.get("/api/forms/" + createForm(type) + "/attachments/" + file).status()).as("只能由所屬單據開啟").isEqualTo(404);
        assertThat(search(name)).containsExactly(formNumber(id));
        assertThat(delete(engineer, uri).body()).isEmpty();
        assertThat(search(name)).isEmpty();
        assertThat(engineer.get("/api/audit-logs/subjects/FORM/" + id).body().path("items").valueStream().map(e -> e.path("action").asString()))
                .contains("FILE_DOWNLOADED", "FILE_PREVIEWED");
    }

    private String formNumber(long id) {
        return form(admin, id).path("form").path("formNumber").asString();
    }

    private List<String> search(String keyword) {
        return engineer.get("/api/search?type=FORM&q=" + java.net.URLEncoder.encode(keyword, StandardCharsets.UTF_8)).body().path("items")
                .valueStream().map(h -> h.path("code").asString()).toList();
    }

    private List<String> comments(long id) {
        return admin.get("/api/forms/" + id + "/comments").body().valueStream().map(c -> c.path("body").asString()).toList();
    }

    @Test
    void anyoneCanCommentWithoutChangingState() {
        long id = createForm(publishedType());
        fire(id, FormEvent.SUBMIT);
        ApiClient viewer = loginAs("VIEWER");
        assertThat(viewer.post("/api/forms/" + id + "/comments", Map.of("body", " ")).status()).isEqualTo(400);
        assertThat(viewer.post("/api/forms/" + id + "/comments", Map.of("body", "為什麼要變更？")).status()).isEqualTo(201);
        assertThat(engineer.post("/api/forms/" + id + "/comments", Map.of("body", "見附件")).body()).hasSize(2);
        assertThat(comments(id)).containsExactly("為什麼要變更？", "見附件");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        assertThat(viewer.get("/api/forms/999999/comments").status()).isEqualTo(404);
    }

    @Test
    void listsAndSearchesForms() {
        Map<String, Object> searchable = field("客戶", "PRODUCT");
        searchable.put("searchable", true);
        long type = publishedType(searchable, field("備註", "TEXT"));
        String title = name();
        long id = created(engineer.post("/api/forms", Map.of("typeId", type, "title", title, "productId", productId, "attributes",
                Map.of(key(type, "客戶"), "" + productId, key(type, "備註"), "x")))).path("form").path("id").asLong();
        long cancelled = createForm(type);
        engineer.post("/api/forms/" + cancelled + "/cancel", Map.of("reason", "x"));

        JsonNode rows = engineer.get("/api/forms?typeId=" + type + "&category=DRAFT").body().path("items");
        assertThat(rows).hasSize(1);
        assertThat(rows.path(0).path("form").path("id").asLong()).isEqualTo(id);
        assertThat(rows.path(0).path("values")).as("只包含可查詢的屬性").hasSize(1);
        assertThat(rows.path(0).path("values").path(key(type, "客戶")).path("text").asString()).startsWith("PD-");
        assertThat(engineer.get("/api/forms?typeId=" + type + "&state=CANCELLED").body().path("total").asInt()).isEqualTo(1);
        assertThat(engineer.get("/api/forms?productId=" + productId + "&ownerId=" + userId(engineer)).body().path("total").asInt()).isEqualTo(2);
        assertThat(engineer.get("/api/forms?productId=" + productId + "&ownerId=" + userId(lead)).body().path("total").asInt()).isZero();
        assertThat(engineer.get("/api/forms?keyword=" + title).body().path("total").asInt()).isEqualTo(1);

        assertThat(search(title)).containsExactly(formNumber(id));
        assertThat(search(formNumber(id).replace("-", ""))).contains(formNumber(id));
        assertThat(update(engineer, id, Map.of("title", "改名" + title.substring(0, 8), "attributes", Map.of())).status()).isEqualTo(200);
        assertThat(search(title)).isEmpty();
        assertThat(delete(lead, "/api/products/" + productId + "?version=1").code()).as("負責單據的產品不能刪除").isEqualTo("in_use");
    }
}
