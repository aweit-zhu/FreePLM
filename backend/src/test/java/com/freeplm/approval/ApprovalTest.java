package com.freeplm.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.common.BusinessDate;
import com.freeplm.form.TestAction;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 送簽、人工關卡、代理、改派與通知。 */
class ApprovalTest extends ApprovalFixture {

    // ---- 送簽 ----

    @Test
    void findsApproversFromEachTeam() {
        long type = typeWith(rdStep("ANY"));
        long mine = submit(createForm(type));
        ApiClient other = loginAs("VIEWER");
        long product2 = product(engineer);
        member(product2, other, "RD_LEAD");
        long second = created(engineer.post("/api/forms", Map.of("typeId", type, "title", "另一產品", "productId", product2)))
                .path("form").path("id").asLong();
        submit(second);
        assertThat(assignees(mine, 0)).containsExactlyInAnyOrder(userId(rd1), userId(rd2));
        assertThat(assignees(second, 0)).containsExactly(userId(other));
    }

    private List<Long> assignees(long form, int step) {
        return step(form, step).path("tasks").valueStream().map(t -> t.path("assigneeId").asLong()).toList();
    }

    @Test
    void listsStepsWithoutApprovers() {
        Map<String, Object> conditional = when(manual("製造", "ANY", role("MANUFACTURING_REP")), "ALL",
                Map.of("source", "FIELD", "key", "f1", "operator", "NOT_EMPTY"));
        long type = publishedType(field("原因", "TEXT"));
        publishFlow(type, rdStep("ANY"), conditional, manual("文管", "ANY", role("DOC_CONTROL_REP")));
        long id = createForm(type);
        Response r = engineer.post("/api/forms/" + id + "/submit", null);
        assertThat(r.code()).isEqualTo("no_assignee");
        assertThat(messages(r)).as("有條件的關卡也要檢查").hasSize(2).anyMatch(m -> m.contains("「製造」") && m.contains("製造代表"))
                .anyMatch(m -> m.contains("「文管」"));
        assertThat(state(id)).isEqualTo("DRAFT");
        assertThat(approval(engineer, id).path("rounds")).isEmpty();
    }

    @Test
    void excludesApplicantAndInactiveUsers() {
        long type = typeWith(rdStep("ANY"), qaStep());
        member(productId, engineer, "RD_LEAD");
        long id = submit(createForm(type));
        assertThat(assignees(id, 0)).doesNotContain(userId(engineer)).hasSize(2);

        deactivate(qa);
        member(productId, engineer, "QA_REP");
        Response r = engineer.post("/api/forms/" + createForm(type) + "/submit", null);
        assertThat(messages(r)).singleElement().asString().contains("品保", "申請人不能簽核自己的單據");
    }

    private void deactivate(ApiClient user) {
        JsonNode u = admin.get("/api/settings/users").body();
        long id = userId(user);
        assertThat(jdbc.sql("UPDATE app_user SET active = false WHERE id = ?").param(id).update()).as("%s", u).isEqualTo(1);
    }

    @Test
    void onlyOwnerSubmits() {
        long id = createForm(typeWith(rdStep("ANY")));
        assertThat(rd1.post("/api/forms/" + id + "/submit", null).code()).isEqualTo("not_owner");
        assertThat(approval(rd1, id).path("canSubmit").asBoolean()).isFalse();
        assertThat(approval(engineer, id).path("canSubmit").asBoolean()).isTrue();
        submit(id);
        assertThat(engineer.post("/api/forms/" + id + "/submit", null).code()).isEqualTo("invalid_transition");
        assertThat(update(engineer, id, Map.of("title", "送簽後修改")).status()).isEqualTo(409);
    }

    // ---- 簽核 ----

    @Test
    void anyModeNeedsOneApproval() {
        long id = submitted(rdStep("ANY"), qaStep());
        long stale = task(rd2, id);
        assertThat(decide(qa, step(id, 1).path("tasks").path(0).path("id").asLong(), "APPROVE", null).code())
                .as("還沒輪到").isEqualTo("not_active");
        assertThat(decide(engineer, stale, "APPROVE", null).code()).isEqualTo("not_assignee");
        approve(id, rd1);
        assertThat(steps(id)).containsExactly("PASSED", "ACTIVE");
        assertThat(decide(rd2, stale, "APPROVE", null).code()).isEqualTo("task_closed");
        assertThat(step(id, 0).path("tasks").valueStream().map(t -> t.path("status").asString())).containsExactlyInAnyOrder("APPROVED", "CANCELLED");
        approve(id, qa);
        assertThat(state(id)).isEqualTo("APPROVED");
        assertThat(approval(admin, id).path("rounds").path(0).path("status").asString()).isEqualTo("APPROVED");
    }

    @Test
    void allModeNeedsEveryone() {
        long id = submitted(rdStep("ALL"));
        approve(id, rd1);
        assertThat(steps(id)).containsExactly("ACTIVE");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        approve(id, rd2);
        assertThat(state(id)).isEqualTo("APPROVED");
    }

    @Test
    void returnAndResubmitStartsOver() {
        long id = submitted(rdStep("ALL"), qaStep());
        approve(id, rd1);
        assertThat(errorFields(decide(rd2, task(rd2, id), "RETURN", "  "))).containsExactly("comment");
        assertThat(decide(rd2, task(rd2, id), "RETURN", "請補資料").status()).isEqualTo(204);
        assertThat(state(id)).isEqualTo("DRAFT");
        assertThat(steps(id)).containsExactly("STOPPED", "STOPPED");
        assertThat(update(engineer, id, Map.of("title", "已補充")).status()).isEqualTo(200);
        submit(id);
        JsonNode rounds = approval(admin, id).path("rounds");
        assertThat(rounds).hasSize(2);
        assertThat(rounds.path(0).path("roundNo").asInt()).isEqualTo(2);
        assertThat(steps(id)).containsExactly("ACTIVE", "WAITING");
        assertThat(rounds.path(1).toString()).contains("請補資料");
    }

    @Test
    void rejectedFormCannotBeResubmitted() {
        long id = submitted(rdStep("ALL"));
        assertThat(errorFields(decide(rd1, task(rd1, id), "REJECT", null))).containsExactly("comment");
        assertThat(decide(rd1, task(rd1, id), "REJECT", "不需要").status()).isEqualTo(204);
        assertThat(state(id)).isEqualTo("REJECTED");
        assertThat(engineer.post("/api/forms/" + id + "/submit", null).status()).isEqualTo(409);
    }

    @Test
    void withdrawCancelsTasks() {
        long id = submitted(rdStep("ANY"));
        long task = task(rd1, id);
        assertThat(rd1.post("/api/forms/" + id + "/withdraw", null).code()).isEqualTo("not_owner");
        assertThat(engineer.post("/api/forms/" + id + "/withdraw", null).status()).isEqualTo(200);
        assertThat(state(id)).isEqualTo("DRAFT");
        assertThat(decide(rd1, task, "APPROVE", null).code()).isEqualTo("task_closed");
        assertThat(rd1.get("/api/approvals").body().path("tasks")).isEmpty();
        assertThat(engineer.post("/api/forms/" + id + "/withdraw", null).code()).isEqualTo("not_in_review");
        submit(id);
        approve(id, rd1);
        assertThat(engineer.post("/api/forms/" + id + "/withdraw", null).code()).as("完成後不能撤回").isEqualTo("not_in_review");
    }

    @Test
    void skipsStepsByCondition() {
        long type = publishedType(field("數量", "NUMBER"), field("類別", "TEXT"));
        String quantity = key(type, "數量");
        Map<String, Object> many = Map.of("source", "FIELD", "key", quantity, "operator", "GE", "value", "100");
        Map<String, Object> urgent = Map.of("source", "FIELD", "key", key(type, "類別"), "operator", "EQ", "value", "緊急");
        publishFlow(type, rdStep("ANY"), when(qaStep(), "ANY", many, urgent));
        assertThat(runTo(type, Map.of(quantity, "99.5"))).containsExactly("PASSED", "SKIPPED");
        assertThat(runTo(type, Map.of(quantity, "100"))).containsExactly("PASSED", "ACTIVE");
        assertThat(runTo(type, Map.of(quantity, "1", key(type, "類別"), "緊急"))).containsExactly("PASSED", "ACTIVE");
        publishFlow(type, rdStep("ANY"), when(qaStep(), "ALL", many, urgent));
        assertThat(runTo(type, Map.of(quantity, "100"))).containsExactly("PASSED", "SKIPPED");
        long id = created(create(engineer, type, Map.of(quantity, "5"))).path("form").path("id").asLong();
        submit(id);
        approve(id, rd1);
        assertThat(step(id, 1).path("note").asString()).contains("數量 大於或等於 100（目前為 5）", "類別 等於 緊急（目前為空白）");
        assertThat(state(id)).as("最後一關略過時直接核准").isEqualTo("APPROVED");
    }

    private List<String> runTo(long type, Map<String, String> attributes) {
        long id = created(create(engineer, type, attributes)).path("form").path("id").asLong();
        submit(id);
        approve(id, rd1);
        return steps(id);
    }

    @Test
    void failedActionRollsBackApproval() {
        long type = publishedType();
        configure(type, c -> items(c, "actions").add(Map.of("event", "APPROVE", "handler", TestAction.CODE, "settings",
                Map.of("note", "核准動作", "fail", true))));
        publishFlow(type, rdStep("ANY"));
        long id = submit(createForm(type));
        long task = task(rd1, id);
        assertThat(decide(rd1, task, "APPROVE", "同意").code()).isEqualTo("test_failed");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        assertThat(steps(id)).containsExactly("ACTIVE");
        assertThat(task(rd1, id)).as("任務仍可處理").isEqualTo(task);
        assertThat(jdbc.sql("SELECT count(*) FROM doc_comment WHERE form_id = ?").param(id).query(Long.class).single()).isZero();
        assertThat(notifications(id)).doesNotContain(note(engineer, "FORM_APPROVED"));
    }

    @Test
    void concurrentDecisionsApplyOnce() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < 5; i++) {
                long id = submitted(rdStep("ANY"));
                long t1 = task(rd1, id);
                long t2 = task(rd2, id);
                List<Callable<Integer>> work = List.of(() -> decide(rd1, t1, "APPROVE", null).status(),
                        () -> decide(rd2, t2, "REJECT", "不同意").status(), () -> engineer.post("/api/forms/" + id + "/withdraw", null).status());
                List<Integer> statuses = new ArrayList<>();
                for (var f : pool.invokeAll(work)) {
                    statuses.add(f.get());
                }
                assertThat(statuses).as("只有一個成立").filteredOn(s -> s < 300).hasSize(1);
                assertThat(statuses).filteredOn(s -> s >= 300).containsOnly(409);
                assertThat(state(id)).isEqualTo(statuses.get(0) < 300 ? "APPROVED" : statuses.get(1) < 300 ? "REJECTED" : "DRAFT");
            }
        } finally {
            pool.shutdown();
        }
    }

    // ---- 代理 ----

    private Response delegate(ApiClient from, ApiClient to, LocalDate start, LocalDate end) {
        return from.post("/api/approval-delegations", Map.of("delegateId", userId(to), "startDate", start.toString(), "endDate", end.toString()));
    }

    @Test
    void delegateActsWithinPeriodOnly() {
        LocalDate today = BusinessDate.today();
        ApiClient d = loginAs("VIEWER");
        ApiClient second = loginAs("VIEWER");
        long id = submitted(rdStep("ANY"));
        long task = task(rd1, id);
        assertThat(delegate(rd1, d, today.plusDays(1), today.plusDays(3)).status()).isEqualTo(201);
        assertThat(decide(d, task, "APPROVE", null).code()).as("尚未開始").isEqualTo("not_assignee");
        assertThat(d.get("/api/approvals").body().path("tasks")).isEmpty();
        assertThat(delegate(rd1, d, today.plusDays(3), today.plusDays(5)).code()).isEqualTo("overlapping");

        long existing = rd1.get("/api/approval-delegations").body().path("mine").path(0).path("id").asLong();
        assertThat(delete(d, "/api/approval-delegations/" + existing).status()).as("只能移除自己的設定").isEqualTo(404);
        assertThat(delete(rd1, "/api/approval-delegations/" + existing).body().path("mine")).isEmpty();
        assertThat(delegate(rd1, d, today, today).body().path("mine")).hasSize(1);
        assertThat(delegate(d, second, today, today).status()).isEqualTo(201);

        assertThat(decide(second, task, "APPROVE", null).code()).as("代理權不可轉移").isEqualTo("not_assignee");
        JsonNode inbox = d.get("/api/approvals").body().path("tasks");
        assertThat(inbox).hasSize(1);
        assertThat(inbox.path(0).path("delegator").asString()).isEqualTo(name(rd1));
        approve(id, d);
        JsonNode acted = step(id, 0).path("tasks").path(0);
        assertThat(acted.path("assigneeName").asString()).isEqualTo(name(rd1));
        assertThat(acted.path("actedByName").asString()).isEqualTo(name(d));

        jdbc.sql("UPDATE approval_delegation SET start_date = ?, end_date = ? WHERE delegator_id = ?")
                .params(today.minusDays(3), today.minusDays(1), userId(rd1)).update();
        long expired = submitted(rdStep("ANY"));
        assertThat(decide(d, task(rd1, expired), "APPROVE", null).code()).as("已經結束").isEqualTo("not_assignee");
    }

    private String name(ApiClient c) {
        return c.get("/api/auth/me").body().path("displayName").asString();
    }

    @Test
    void applicantCannotActAsDelegate() {
        LocalDate today = BusinessDate.today();
        assertThat(delegate(rd1, engineer, today, today).status()).isEqualTo(201);
        long id = submitted(rdStep("ANY"));
        assertThat(engineer.get("/api/approvals").body().path("tasks")).isEmpty();
        assertThat(approval(engineer, id).path("tasks")).isEmpty();
        assertThat(decide(engineer, task(rd1, id), "APPROVE", null).code()).isEqualTo("self_approval");
        assertThat(notifications(id)).doesNotContain(note(engineer, "APPROVAL_PENDING"));
    }

    @Test
    void validatesDelegation() {
        LocalDate today = BusinessDate.today();
        assertThat(delegate(rd1, rd1, today, today).code()).isEqualTo("self_delegation");
        assertThat(delegate(rd1, rd2, today, today.minusDays(1)).code()).isEqualTo("invalid_period");
        assertThat(delegate(rd1, rd2, today.minusDays(5), today.minusDays(1)).code()).isEqualTo("invalid_period");
        deactivate(qa);
        assertThat(rd1.post("/api/approval-delegations", Map.of("delegateId", jdbc.sql("SELECT id FROM app_user WHERE NOT active LIMIT 1")
                .query(Long.class).single(), "startDate", today.toString(), "endDate", today.toString())).code()).isEqualTo("user_unavailable");
    }

    // ---- 改派與移交 ----

    private Response reassign(ApiClient by, long task, long user, String reason) {
        return by.post("/api/approval-tasks/" + task + "/reassign", Map.of("userId", user, "reason", reason));
    }

    @Test
    void adminReassignsTask() {
        ApiClient next = loginAs("VIEWER");
        long id = submitted(rdStep("ALL"));
        long task = task(rd1, id);
        assertThat(reassign(engineer, task, userId(next), "離職").status()).isEqualTo(403);
        assertThat(reassign(admin, task, userId(next), " ").status()).isEqualTo(400);
        assertThat(reassign(admin, task, userId(engineer), "x").code()).isEqualTo("self_approval");
        assertThat(reassign(admin, task, userId(rd2), "x").code()).isEqualTo("duplicate_assignee");
        long left = userId(qa);
        deactivate(qa);
        assertThat(reassign(admin, task, left, "x").code()).isEqualTo("user_unavailable");
        assertThat(reassign(admin, task, userId(next), "離職").status()).isEqualTo(204);
        assertThat(decide(rd1, task, "APPROVE", null).code()).isEqualTo("task_closed");
        assertThat(reassign(admin, task, userId(next), "再一次").code()).isEqualTo("task_closed");
        assertThat(notifications(id)).contains(note(next, "APPROVAL_PENDING"));
        approve(id, rd2, next);
        assertThat(state(id)).isEqualTo("APPROVED");
        JsonNode tasks = step(id, 0).path("tasks");
        assertThat(tasks.path(0).path("reassignReason").asString()).isEqualTo("離職");
        assertThat(tasks.path(2).path("reassignedFromId").asLong()).isEqualTo(task);
        assertThat(jdbc.sql("SELECT reason FROM audit_log WHERE subject_type = 'FORM' AND subject_id = ? AND action = 'TASK_REASSIGNED'")
                .param(id).query(String.class).single()).isEqualTo("離職");
    }

    @Test
    void reassignsStepNotReachedYet() {
        ApiClient next = loginAs("VIEWER");
        long id = submitted(rdStep("ANY"), qaStep());
        long waiting = step(id, 1).path("tasks").path(0).path("id").asLong();
        assertThat(reassign(admin, waiting, userId(next), "出差").status()).isEqualTo(204);
        assertThat(notifications(id)).doesNotContain(note(next, "APPROVAL_PENDING"));
        approve(id, rd1, next);
        assertThat(state(id)).isEqualTo("APPROVED");
    }

    @Test
    void listsOpenTasksOfUser() {
        long id = submitted(rdStep("ANY"), qaStep());
        String number = form(admin, id).path("form").path("formNumber").asString();
        // qa 還沒輪到，仍應列出
        long user = userId(qa);
        Response r = admin.post("/api/settings/users/" + user + "/deactivate", Map.of("version",
                jdbc.sql("SELECT version FROM app_user WHERE id = ?").param(user).query(Integer.class).single()));
        assertThat(r.body().toString()).contains("待簽任務", number, "品保");
        assertThat(userActive(user)).isFalse();
        long member = jdbc.sql("SELECT id FROM team_member WHERE user_id = ? AND product_id = ?").params(userId(rd1), productId)
                .query(Long.class).single();
        Response removed = lead.post("/api/teams/PRODUCT/" + productId + "/members/" + member + "/leave", null);
        assertThat(removed.status()).as("仍有待簽任務不能離開團隊").isEqualTo(409);
        assertThat(removed.body().toString()).contains(number);
    }

    private boolean userActive(long id) {
        return jdbc.sql("SELECT active FROM app_user WHERE id = ?").param(id).query(Boolean.class).single();
    }

    @Test
    void cannotTransferToPendingApprover() {
        ApiClient other = loginAs("RD_ENGINEER");
        member(productId, other, "RD_LEAD");
        long id = submitted(rdStep("ANY"));
        assertThat(transfer(id, other).code()).isEqualTo("has_approval_task");
        ApiClient free = loginAs("RD_ENGINEER");
        member(productId, free, "RD_MEMBER");
        Response moved = transfer(id, free);
        assertThat(moved.status()).as("%s", moved.body()).isLessThan(300);
        // 原申請人仍不能簽核自己送出的單據
        assertThat(reassign(admin, task(rd1, id), userId(engineer), "x").code()).isEqualTo("self_approval");
        approve(id, rd1);
        assertThat(notifications(id)).contains(note(free, "FORM_APPROVED"));
    }

    private Response transfer(long id, ApiClient to) {
        return admin.post("/api/forms/" + id + "/transfer", Map.of("userId", userId(to), "reason", "離職", "version",
                form(admin, id).path("form").path("version").asInt()));
    }

    // ---- 通知與待簽清單 ----

    @Test
    void notifiesApproversDelegatesAndApplicant() {
        LocalDate today = BusinessDate.today();
        ApiClient d = loginAs("VIEWER");
        assertThat(delegate(rd1, d, today, today).status()).isEqualTo(201);
        long id = submitted(rdStep("ANY"), qaStep());
        assertThat(notifications(id)).containsExactlyInAnyOrder(note(rd1, "APPROVAL_PENDING"), note(rd2, "APPROVAL_PENDING"),
                note(d, "APPROVAL_PENDING"));
        approve(id, d);
        assertThat(notifications(id)).contains(note(qa, "APPROVAL_PENDING")).hasSize(4);
        assertThat(decide(qa, task(qa, id), "RETURN", "缺少報告").status()).isEqualTo(204);
        assertThat(notifications(id)).contains(note(engineer, "FORM_RETURNED")).hasSize(5);
        assertThat(jdbc.sql("SELECT message FROM notification WHERE subject_id = ? AND type = 'FORM_RETURNED'").param(id)
                .query(String.class).single()).contains("缺少報告");
        submit(id);
        approve(id, rd1, qa);
        assertThat(notifications(id)).contains(note(engineer, "FORM_APPROVED"));
        long rejected = submitted(rdStep("ANY"));
        decide(rd1, task(rd1, rejected), "REJECT", "不需要");
        assertThat(notifications(rejected)).contains(note(engineer, "FORM_REJECTED"));
    }

    @Test
    void inboxShowsDueDates() {
        long id = submitted(rdStep("ANY"));
        LocalDate today = BusinessDate.today();
        JsonNode mine = rd1.get("/api/approvals").body();
        assertThat(mine.path("tasks").path(0).path("dueDate").asString()).isEqualTo(today.plusDays(3).toString());
        assertThat(mine.path("tasks").path(0).path("overdue").asBoolean()).isFalse();
        assertThat(mine.path("programErrors")).isEmpty();
        jdbc.sql("UPDATE approval_step s SET started_at = now() - interval '4 days' FROM approval_instance i WHERE i.id = s.instance_id AND i.form_id = ?")
                .param(id).update();
        assertThat(rd1.get("/api/approvals").body().path("tasks").path(0).path("overdue").asBoolean()).isTrue();
        assertThat(step(id, 0).path("overdue").asBoolean()).isTrue();
    }
}
