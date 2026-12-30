package com.freeplm.phase;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.change.ChangeFixture;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** 階段審查，以及專案的暫停、恢復與取消。產品與專案的經理為 lead。 */
class PhaseReviewTest extends ChangeFixture {

    private ApiClient maker;

    @BeforeEach
    void setUpTeam() {
        maker = loginAs("VIEWER");
        member(productId, maker, "MANUFACTURING_REP");
    }

    // ---- 操作 ----

    private Response tryStart(ApiClient by, String kind, long id, String phase, String note) {
        long target = subject(kind, id).path("progress").path("phases").valueStream().filter(p -> p.path("code").asString().equals(phase))
                .findFirst().orElseThrow().path("id").asLong();
        Map<String, Object> body = new HashMap<>(Map.of("targetPhaseId", target));
        body.put("note", note);
        return by.post("/api/phase-reviews/subjects/" + kind + "/" + id, body);
    }

    private long start(String kind, long id, String phase, String note) {
        return created(tryStart(lead, kind, id, phase, note)).path("formId").asLong();
    }

    private JsonNode subject(String kind, long id) {
        return admin.get("/api/" + kind.toLowerCase() + "s/" + id).body();
    }

    private String phase(String kind, long id) {
        return subject(kind, id).path(kind.toLowerCase()).path("phaseLabel").asString();
    }

    private JsonNode review(long form) {
        return admin.get("/api/phase-reviews/" + form).body();
    }

    private long check(long form, String description) {
        return review(form).path("checks").valueStream().map(c -> c.path("result"))
                .filter(c -> c.path("description").asString().equals(description)).findFirst().orElseThrow().path("itemId").asLong();
    }

    private Response tryConfirm(ApiClient by, long form, String description) {
        return by.put("/api/phase-reviews/" + form + "/checks/" + check(form, description), Map.of("note", "報告如附件"));
    }

    private void confirm(ApiClient by, long form, String description) {
        ok(tryConfirm(by, form, description));
    }

    private Response trySubmitReview(long form) {
        return lead.post("/api/forms/" + form + "/submit", null);
    }

    private void pass(long form) {
        ok(trySubmitReview(form));
        approve(form, qa, maker, rd1);
    }

    /** 直接設定階段，用於不需要經過審查的前置資料。 */
    private void place(String kind, long id, String phase) {
        String table = kind.toLowerCase();
        jdbc.sql("UPDATE " + table + " SET phase_id = (SELECT s.id FROM lifecycle_phase s JOIN lifecycle_phase c ON c.template_id = s.template_id"
                + " WHERE c.id = " + table + ".phase_id AND s.code = ?) WHERE id = ?").params(phase, id).update();
    }

    /** 專案的團隊有研發主管、品保代表與製造代表。 */
    private long project(Long... products) {
        long id = created(lead.post("/api/projects", Map.of("code", unique("PJ-"), "name", "測試專案", "startDate", "2027-01-01", "endDate",
                "2027-12-31", "productIds", Arrays.asList(products), "managerId", userId(lead)))).path("project").path("id").asLong();
        join(id, rd1, "RD_LEAD");
        join(id, qa, "QA_REP");
        join(id, maker, "MANUFACTURING_REP");
        return id;
    }

    private void join(long project, ApiClient user, String role) {
        ok(lead.post("/api/teams/PROJECT/" + project + "/members", Map.of("userId", userId(user), "teamRoleId", role(role))));
    }

    private Response tryProjectForm(long project) {
        return engineer.post("/api/forms", Map.of("typeId", typeId("IC"), "title", "專案的單據", "projectId", project, "attributes", Map.of()));
    }

    private Response runState(ApiClient by, long project, String state) {
        return by.post("/api/projects/" + project + "/run-state", Map.of("state", state, "reason", "客戶調整時程"));
    }

    private String partNumber(long part) {
        return detail(part).path("part").path("partNumber").asString();
    }

    // ---- 階段審查 ----

    @Test
    void advancesFromConceptToProduction() {
        long finished = make(productId);
        finishedGood(productId, finished);

        long first = start("PRODUCT", productId, "DEVELOPMENT", null);
        confirm(rd1, first, "產品需求與規格已確認");
        pass(first);
        assertThat(phase("PRODUCT", productId)).isEqualTo("開發");
        assertThat(notifications(first)).contains(note(lead, "FORM_APPROVED"));
        assertThat(jdbc.sql("SELECT recipient_id FROM notification WHERE type = 'PHASE_CHANGED' AND subject_type = 'PRODUCT' AND subject_id = ?")
                .param(productId).query(Long.class).list())
                .containsExactlyInAnyOrder(userId(lead), userId(engineer), userId(rd1), userId(rd2), userId(qa), userId(maker));

        release(finished, JAN);
        releasedBom(finished, released(createPart(name())));
        long second = start("PRODUCT", productId, "PILOT", null);
        confirm(qa, second, "設計驗證測試已完成");
        pass(second);
        long third = start("PRODUCT", productId, "PRODUCTION", "治具於月底完成");
        confirm(qa, third, "試產檢驗已通過");
        pass(third);

        JsonNode product = subject("PRODUCT", productId);
        assertThat(product.path("product").path("requiresEc").asBoolean()).isTrue();
        JsonNode history = product.path("progress").path("history");
        assertThat(history.findValuesAsString("label")).containsExactly("量產", "試產", "開發", "概念");
        assertThat(history.path(0).path("formId").asLong()).isEqualTo(third);
        assertThat(history.path(3).path("formNumber").isNull()).isTrue();
        assertThat(admin.get("/api/forms/" + third).body().path("form").path("stateLabel").asString()).isEqualTo("已通過");
        // 進入量產後，成品只能走 EC
        assertThat(tryAdd(engineer, form("IC", Map.of()), "PART", finished, "REVISE").code()).isEqualTo("ec_required");
    }

    @Test
    void requiredChecksMustPass() {
        long finished = make(productId);
        finishedGood(productId, finished);
        bom(finished, lines(createPart(name())));
        place("PRODUCT", productId, "PILOT");

        long form = start("PRODUCT", productId, "PRODUCTION", "其他項目於量產後補齊");
        Response r = trySubmitReview(form);
        assertThat(r.code()).isEqualTo("incomplete");
        assertThat(messages(r)).containsExactly("「成品 BOM 已發行」尚未通過：" + partNumber(finished) + " 的 BOM 尚未發行",
                "「試產檢驗已通過」尚未通過：須由品保代表確認");
        assertThat(phase("PRODUCT", productId)).isEqualTo("試產");
    }

    @Test
    void productWithoutFinishedPartIsNotReady() {
        place("PRODUCT", productId, "PILOT");
        long form = start("PRODUCT", productId, "PRODUCTION", "說明");
        assertThat(messages(trySubmitReview(form))).anyMatch(m -> m.contains("尚未設定成品料號"));
    }

    @Test
    void unfinishedOptionalChecksNeedExplanation() {
        place("PRODUCT", productId, "DEVELOPMENT");
        long form = start("PRODUCT", productId, "PILOT", null);
        confirm(qa, form, "設計驗證測試已完成");
        assertThat(messages(trySubmitReview(form))).containsExactly("請說明未完成的項目：成品 BOM 已發行");

        JsonNode detail = lead.get("/api/forms/" + form).body().path("form");
        ok(lead.put("/api/forms/" + form, Map.of("title", "進入試產", "productId", productId, "attributes",
                Map.of("note", "試產期間完成 BOM"), "version", detail.path("version").asInt())));
        ok(trySubmitReview(form));
    }

    @Test
    void onlyAdjacentPhasesAndOneReviewAtATime() {
        assertThat(tryStart(lead, "PRODUCT", productId, "PILOT", null).code()).isEqualTo("phase_not_adjacent");
        assertThat(tryStart(lead, "PRODUCT", productId, "CONCEPT", null).code()).isEqualTo("phase_not_adjacent");
        assertThat(tryStart(rd1, "PRODUCT", productId, "DEVELOPMENT", null).code()).isEqualTo("manager_required");
        // 只能由產品或專案建立，不能直接新增單據
        assertThat(create(lead, typeId("PR"), Map.of()).code()).isEqualTo("permission_required");

        String subject = "/api/phase-reviews/subjects/PRODUCT/" + productId;
        assertThat(lead.get(subject).body().path("targets").findValuesAsString("label")).containsExactly("開發");
        assertThat(rd1.get(subject).body().path("targets")).isEmpty();
        long form = start("PRODUCT", productId, "DEVELOPMENT", null);
        assertThat(lead.get(subject).body().path("open").path("formId").asLong()).isEqualTo(form);
        assertThat(tryStart(lead, "PRODUCT", productId, "DEVELOPMENT", null).code()).isEqualTo("review_exists");
        ok(cancel(lead, form));
        start("PRODUCT", productId, "DEVELOPMENT", null);
    }

    @Test
    void returningToPreviousPhaseNeedsReason() {
        place("PRODUCT", productId, "PILOT");
        long form = start("PRODUCT", productId, "DEVELOPMENT", null);
        assertThat(review(form).path("backward").asBoolean()).isTrue();
        confirm(rd1, form, "產品需求與規格已確認");
        assertThat(codes(trySubmitReview(form))).containsExactly("reason_required");
        assertThat(phase("PRODUCT", productId)).isEqualTo("試產");

        ok(cancel(lead, form));
        long again = start("PRODUCT", productId, "DEVELOPMENT", "試產發現結構問題，需要重新設計");
        confirm(rd1, again, "產品需求與規格已確認");
        pass(again);
        assertThat(phase("PRODUCT", productId)).isEqualTo("開發");
    }

    @Test
    void automaticChecksRunAgainBeforeAdvancing() {
        long finished = released(make(productId));
        finishedGood(productId, finished);
        releasedBom(finished, released(createPart(name())));
        place("PRODUCT", productId, "PILOT");
        long form = start("PRODUCT", productId, "PRODUCTION", "其他項目量產後補齊");
        confirm(qa, form, "試產檢驗已通過");
        ok(trySubmitReview(form));
        approve(form, qa, maker);
        long added = make(productId);
        finishedGood(productId, added);

        Response r = decide(rd1, task(rd1, form), "APPROVE", null);
        assertThat(r.code()).isEqualTo("phase_check_failed");
        assertThat(messages(r)).containsExactly("「成品 BOM 已發行」尚未通過：" + partNumber(added) + " 尚未建立 BOM");
        assertThat(phase("PRODUCT", productId)).isEqualTo("試產");
        // 畫面仍顯示送簽時的結果
        assertThat(review(form).path("checks").path(0).path("result").path("passed").asBoolean()).isTrue();
        jdbc.sql("DELETE FROM product_item WHERE part_id = ?").param(added).update();
        approve(form, rd1);
        assertThat(phase("PRODUCT", productId)).isEqualTo("量產");
    }

    @Test
    void onlyResponsibleRoleConfirmsWhileDraft() {
        long form = start("PRODUCT", productId, "DEVELOPMENT", null);
        String item = "產品需求與規格已確認";
        assertThat(tryConfirm(qa, form, item).code()).isEqualTo("team_role_required");
        assertThat(rd1.get("/api/phase-reviews/" + form).body().path("checks").path(0).path("canConfirm").asBoolean()).isTrue();
        assertThat(qa.get("/api/phase-reviews/" + form).body().path("checks").path(0).path("canConfirm").asBoolean()).isFalse();
        confirm(rd1, form, item);
        ok(rd2.send(HttpMethod.DELETE, "/api/phase-reviews/" + form + "/checks/" + check(form, item), null));
        assertThat(review(form).path("checks").path(0).path("result").path("passed").asBoolean()).isFalse();
        confirm(rd2, form, item);
        ok(trySubmitReview(form));
        assertThat(tryConfirm(rd1, form, item).code()).isEqualTo("not_editable");

        // 退回後確認仍有效，可以直接再次送簽；否決後可以重新建立
        assertThat(decide(qa, task(qa, form), "RETURN", "請補充").status()).isEqualTo(204);
        ok(trySubmitReview(form));
        assertThat(decide(qa, task(qa, form), "REJECT", "暫不進行").status()).isEqualTo(204);
        assertThat(phase("PRODUCT", productId)).isEqualTo("概念");
        start("PRODUCT", productId, "DEVELOPMENT", null);
    }

    @Test
    void subjectIsFixedAndOwnerMustBeManager() {
        long form = start("PRODUCT", productId, "DEVELOPMENT", null);
        confirm(rd1, form, "產品需求與規格已確認");
        JsonNode detail = lead.get("/api/forms/" + form).body().path("form");
        assertThat(lead.put("/api/forms/" + form, Map.of("title", "x", "productId", product(), "attributes", Map.of(), "version",
                detail.path("version").asInt())).code()).isEqualTo("subject_fixed");

        assertThat(admin.post("/api/forms/" + form + "/transfer", Map.of("userId", userId(rd1), "reason", "交接")).code())
                .isEqualTo("permission_required");
        member(productId, rd2, "PRODUCT_MANAGER");
        long manager = jdbc.sql("SELECT m.id FROM team_member m JOIN team_role r ON r.id = m.team_role_id AND r.code = 'PRODUCT_MANAGER'"
                + " WHERE m.product_id = ? AND m.user_id = ?").params(productId, userId(lead)).query(Long.class).single();
        String leave = "/api/teams/PRODUCT/" + productId + "/members/" + manager + "/leave";
        assertThat(messages(lead.post(leave, null))).anyMatch(m -> m.startsWith("階段審查單"));
        // 仍以其他角色留在團隊時可以卸任經理，但須先移交才能送簽
        member(productId, lead, "MEMBER");
        ok(lead.post(leave, null));
        assertThat(codes(trySubmitReview(form))).containsExactly("manager_required");
        ok(admin.post("/api/forms/" + form + "/transfer", Map.of("userId", userId(rd2), "reason", "交接")));
        ok(rd2.post("/api/forms/" + form + "/submit", null));
    }

    @Test
    void discontinuingListsPartsOnlyForThisProduct() {
        long own = released(make(productId));
        make(productId, product(engineer));
        createPart(name());
        place("PRODUCT", productId, "PRODUCTION");
        long form = start("PRODUCT", productId, "DISCONTINUED", "停產通知另行安排");
        assertThat(review(form).path("retiring").valueStream().map(p -> p.path("id").asLong())).containsExactly(own);
        pass(form);
        assertThat(phase("PRODUCT", productId)).isEqualTo("停產");
        assertThat(detail(own).path("part").path("obsoleteFrom").isNull()).isTrue();
        assertThat(review(start("PRODUCT", productId, "PRODUCTION", "恢復生產")).path("retiring").isNull()).isTrue();
    }

    // ---- 專案 ----

    @Test
    void closingProjectChecksProductTeamsAndForms() {
        long empty = product();
        long project = project(productId, empty);
        place("PROJECT", project, "PVT");
        long open = created(tryProjectForm(project)).path("form").path("id").asLong();
        long form = start("PROJECT", project, "CLOSED", null);
        confirm(qa, form, "生產驗證（PVT）已完成");
        String code = subject("PRODUCT", empty).path("product").path("code").asString();
        assertThat(messages(trySubmitReview(form))).hasSize(2).anyMatch(m -> m.endsWith("：" + code + " 測試產品 沒有研發成員"))
                .anyMatch(m -> m.contains("專案的單據（草稿）"));

        member(empty, engineer, "RD_MEMBER");
        ok(cancel(engineer, open));
        pass(form);
        JsonNode closed = subject("PROJECT", project).path("project");
        assertThat(closed.path("runState").asString()).isEqualTo("CLOSED");
        assertThat(closed.path("phaseLabel").asString()).isEqualTo("結案");
        assertThat(phase("PRODUCT", productId)).isEqualTo("概念");
        assertThat(lead.get("/api/phase-reviews/subjects/PROJECT/" + project).body().path("targets")).isEmpty();
        assertThat(tryStart(lead, "PROJECT", project, "PVT", "x").code()).isEqualTo("project_closed");
        assertThat(runState(lead, project, "ACTIVE").code()).isEqualTo("invalid_run_state");
    }

    @Test
    void managerPausesResumesAndCancelsProject() {
        long project = project(productId);
        assertThat(runState(rd1, project, "PAUSED").code()).isEqualTo("manager_required");
        assertThat(lead.post("/api/projects/" + project + "/run-state", Map.of("state", "PAUSED", "reason", " ")).status()).isEqualTo(400);
        assertThat(runState(lead, project, "CLOSED").code()).isEqualTo("invalid_run_state");
        ok(runState(lead, project, "PAUSED"));
        assertThat(runState(lead, project, "PAUSED").code()).isEqualTo("invalid_run_state");
        ok(runState(lead, project, "ACTIVE"));

        long form = created(tryProjectForm(project)).path("form").path("id").asLong();
        Response r = runState(lead, project, "CANCELLED");
        assertThat(r.code()).isEqualTo("open_forms");
        assertThat(messages(r)).hasSize(1).allMatch(m -> m.endsWith("專案的單據（草稿）"));
        ok(cancel(engineer, form));
        JsonNode cancelled = runState(lead, project, "CANCELLED").body();
        assertThat(cancelled.path("project").path("runState").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("runStates")).isEmpty();
        assertThat(runState(lead, project, "ACTIVE").code()).isEqualTo("invalid_run_state");
        assertThat(tryProjectForm(project).code()).isEqualTo("project_closed");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE subject_type = 'PROJECT' AND subject_id = ? AND action = 'STATE_CHANGED'"
                + " AND reason = '客戶調整時程'").param(project).query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void pausedProjectTeamCannotEditDedicatedParts() {
        ApiClient other = loginAs("RD_ENGINEER");
        long project = project(productId);
        join(project, other, "RD_MEMBER");
        long part = make(productId);
        ok(act(other, "PART", part, "checkout", null));
        ok(act(other, "PART", part, "cancel", null));
        ok(runState(lead, project, "PAUSED"));
        assertThat(act(other, "PART", part, "checkout", null).code()).isEqualTo("not_in_team");
        ok(act(engineer, "PART", part, "checkout", null));
    }
}
