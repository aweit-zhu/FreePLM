package com.freeplm.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class FlowTest extends ApprovalFixture {

    @Test
    void loadsDefaultFlows() {
        Map<String, List<String>> expected = Map.of("IC", List.of("RD_LEAD", "QA_REP"), "BA", List.of("RD_LEAD", "QA_REP"),
                "DC", List.of("RD_LEAD", "DOC_CONTROL_REP"), "ECR", List.of("RD_LEAD", "QA_REP", "MANUFACTURING_REP"),
                "ECN", List.of("RD_LEAD", "QA_REP", "DOC_CONTROL_REP"), "PR", List.of("QA_REP", "MANUFACTURING_REP", "RD_LEAD"));
        expected.forEach((code, roles) -> assertThat(jdbc.sql("""
                SELECT r.code FROM approval_template t JOIN form_type f ON f.id = t.form_type_id
                JOIN approval_template_step s ON s.template_id = t.id JOIN approval_step_assignee a ON a.template_step_id = s.id
                JOIN team_role r ON r.id = a.team_role_id WHERE f.code = ? AND t.version_no = 1 ORDER BY s.step_no
                """).param(code).query(String.class).list()).as(code).isEqualTo(roles));
    }

    @Test
    void requiresUnconditionalManualStep() {
        long type = publishedType();
        Map<String, Object> p = programStep();
        assertThat(messages(tryPublishFlow(type, p))).containsExactly("至少要有一個「一律需要」的人工關卡");
        assertThat(messages(tryPublishFlow(type, p, when(rdStep("ANY"), "ALL", addApproval(p)))))
                .containsExactly("至少要有一個「一律需要」的人工關卡");
        assertThat(tryPublishFlow(type).status()).as("沒有任何關卡").isEqualTo(422);
        assertThat(flow(type).path("published").path("versionNo").asInt()).as("仍使用原本的版本").isEqualTo(1);
    }

    @Test
    void rejectsUnknownProgramResults() {
        long type = publishedType(field("數量", "NUMBER"), field("附件", "ATTACHMENT"));
        Map<String, Object> p = programStep();
        // 條件排在程式之前、引用沒有的回傳值、引用附件、型別不符
        assertThat(messages(tryPublishFlow(type, rdStep("ANY"), when(qaStep(), "ALL", costOver(p, "1")), p)))
                .singleElement().asString().contains("前面沒有對應的程式關卡");
        assertThat(messages(tryPublishFlow(type, rdStep("ANY"), p, when(qaStep(), "ALL",
                Map.of("source", "OUTPUT", "step", p.get("key"), "key", "nope", "operator", "GT", "value", "1")))))
                .singleElement().asString().contains("沒有提供的回傳值");
        assertThat(messages(tryPublishFlow(type, rdStep("ANY"), when(qaStep(), "ANY",
                Map.of("source", "FIELD", "key", key(type, "附件"), "operator", "NOT_EMPTY"),
                Map.of("source", "FIELD", "key", key(type, "數量"), "operator", "GT", "value", "abc"),
                Map.of("source", "FIELD", "key", key(type, "數量"), "operator", "CONTAINS", "value", "1"),
                Map.of("source", "FACT", "key", "NOPE"))))).hasSize(4);
        assertThat(messages(tryPublishFlow(type, rdStep("ANY"), p, when(qaStep(), "ALL", addApproval(p), costOver(p, "1")))))
                .singleElement().asString().contains("可能略過加簽");
        assertThat(tryPublishFlow(type, rdStep("ANY"), p, when(qaStep(), "ANY", addApproval(p), costOver(p, "1"))).status()).isEqualTo(200);
    }

    @Test
    void rejectsIncompleteSteps() {
        long type = publishedType();
        Map<String, Object> empty = rdStep("ANY");
        empty.put("assignees", List.of());
        Map<String, Object> gone = qaStep();
        gone.put("assignees", List.of(Map.of("teamRoleId", 999999)));
        assertThat(saveFlow(type, gone).code()).isEqualTo("invalid_reference");
        jdbc.sql("UPDATE app_user SET active = false WHERE id = ?").param(userId(rd2)).update();
        gone.put("assignees", List.of(Map.of("userId", jdbc.sql("SELECT max(user_id) FROM team_member WHERE product_id = ? AND team_role_id = ?")
                .params(productId, role("RD_LEAD")).query(Long.class).single())));
        Map<String, Object> program = programStep();
        program.put("handler", "UNKNOWN");
        Map<String, Object> waiting = programStep();
        waiting.put("waitMode", "CALLBACK");
        assertThat(messages(tryPublishFlow(type, empty, gone, program, waiting))).anyMatch(m -> m.contains("需要指定簽核人"))
                .anyMatch(m -> m.contains("不存在或已停用")).anyMatch(m -> m.contains("使用中的程式")).anyMatch(m -> m.contains("不能等待回呼"))
                .anyMatch(m -> m.contains("「檢查」重複"));
    }

    @Test
    void draftDoesNotAffectSubmissionAndVersionsAreKept() {
        long type = typeWith(rdStep("ANY"));
        long first = submit(createForm(type));
        assertThat(saveFlow(type, rdStep("ANY"), qaStep()).status()).isEqualTo(200);
        assertThat(steps(submit(createForm(type)))).as("草稿尚未發布").hasSize(1);
        publishFlow(type, rdStep("ANY"), qaStep());
        assertThat(steps(first)).as("簽核中的單據沿用送簽時的流程").hasSize(1);
        assertThat(steps(submit(createForm(type)))).hasSize(2);
        approve(first, rd1);
        assertThat(state(first)).isEqualTo("APPROVED");
        assertThat(flow(type).path("published").path("versionNo").asInt()).isEqualTo(3);
    }

    @Test
    void managesDraft() {
        long type = publishedType();
        Response saved = saveFlow(type);
        assertThat(saved.body().path("draft")).as("可先儲存沒有關卡的草稿").isEmpty();
        assertThat(saved.body().path("draftVersion").asInt()).isEqualTo(1);
        assertThat(admin.put("/api/settings/approval-flows/" + type + "/draft", Map.of("steps", List.of(), "version", 0)).code())
                .isEqualTo("stale_version");
        String uri = "/api/settings/approval-flows/" + type + "/draft?version=";
        assertThat(delete(admin, uri + 0).code()).isEqualTo("stale_version");
        JsonNode after = delete(admin, uri + 1).body();
        assertThat(after.path("draft").isNull()).isTrue();
        assertThat(admin.post("/api/settings/approval-flows/" + type + "/publish", Map.of("version", 1)).code()).isEqualTo("no_draft");
        for (ApiClient c : List.of(engineer, lead)) {
            assertThat(c.get("/api/settings/approval-flows").status()).isEqualTo(403);
            assertThat(c.get("/api/settings/approval-flows/options").status()).isEqualTo(403);
        }
        assertThat(admin.get("/api/settings/approval-flows/options").body().path("builtins").toString()).contains("測試程式", "預估成本");
    }

    @Test
    void publishIsAudited() {
        long type = typeWith(rdStep("ALL"), programStep());
        String after = jdbc.sql("SELECT after_data::text FROM audit_log WHERE subject_type = 'APPROVAL_FLOW' AND subject_id = ? ORDER BY id DESC LIMIT 1")
                .param(type).query(String.class).single();
        assertThat(after).contains("研發（研發主管，會簽，3 天）", "檢查（程式 測試程式，1 天）");
    }
}
