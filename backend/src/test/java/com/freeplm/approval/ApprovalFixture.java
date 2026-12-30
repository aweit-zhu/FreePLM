package com.freeplm.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.form.FormFixture;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.WorkflowProgram.ProgramResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 簽核測試共用的操作。預設產品的團隊有研發主管 rd1、rd2 與品保代表 qa，申請人為 engineer。 */
public abstract class ApprovalFixture extends FormFixture {

    @Autowired
    protected TestProgram program;
    protected ApiClient rd1;
    protected ApiClient rd2;
    protected ApiClient qa;

    @BeforeEach
    void setUpApproval() {
        rd1 = loginAs("VIEWER");
        rd2 = loginAs("VIEWER");
        qa = loginAs("VIEWER");
        member(productId, rd1, "RD_LEAD");
        member(productId, rd2, "RD_LEAD");
        member(productId, qa, "QA_REP");
    }

    protected void member(long product, ApiClient user, String role) {
        assertThat(lead.post("/api/teams/PRODUCT/" + product + "/members", Map.of("userId", userId(user), "teamRoleId", role(role)))
                .status()).isEqualTo(201);
    }

    protected Map<String, Object> rdStep(String mode) {
        return manual("研發", mode, role("RD_LEAD"));
    }

    protected Map<String, Object> qaStep() {
        return manual("品保", "ANY", role("QA_REP"));
    }

    protected static Map<String, Object> programStep() {
        return new HashMap<>(Map.of("key", unique("p"), "name", "檢查", "kind", "PROGRAM", "handler", TestProgram.CODE, "dueDays", 1));
    }

    @SafeVarargs
    protected static Map<String, Object> when(Map<String, Object> step, String match, Map<String, Object>... rules) {
        step.put("condition", Map.of("match", match, "rules", List.of(rules)));
        return step;
    }

    protected static Map<String, Object> addApproval(Map<String, Object> program) {
        return Map.of("source", "ADD_APPROVAL", "step", program.get("key"));
    }

    protected static Map<String, Object> costOver(Map<String, Object> program, String value) {
        return Map.of("source", "OUTPUT", "step", program.get("key"), "key", "cost", "operator", "GT", "value", value);
    }

    /** 以指定流程建立單據類型。 */
    @SafeVarargs
    protected final long typeWith(Map<String, Object>... steps) {
        long type = publishedType();
        publishFlow(type, steps);
        return type;
    }

    @SafeVarargs
    protected final long submitted(Map<String, Object>... steps) {
        return submit(createForm(typeWith(steps)));
    }

    protected long submit(long form) {
        Response r = engineer.post("/api/forms/" + form + "/submit", null);
        assertThat(r.status()).as("%s", r.body()).isEqualTo(200);
        return form;
    }

    protected JsonNode approval(ApiClient by, long form) {
        return by.get("/api/forms/" + form + "/approval").body();
    }

    protected JsonNode step(long form, int index) {
        return approval(admin, form).path("rounds").path(0).path("steps").path(index);
    }

    /** 最近一次送簽各關卡的狀態。 */
    protected List<String> steps(long form) {
        return approval(admin, form).path("rounds").path(0).path("steps").valueStream().map(s -> s.path("status").asString()).toList();
    }

    protected long task(ApiClient by, long form) {
        return approval(by, form).path("tasks").path(0).path("id").asLong();
    }

    protected Response decide(ApiClient by, long taskId, String decision, String comment) {
        Map<String, Object> body = new HashMap<>(Map.of("decision", decision));
        body.put("comment", comment);
        return by.post("/api/approval-tasks/" + taskId + "/decide", body);
    }

    protected void approve(long form, ApiClient... people) {
        Arrays.stream(people).forEach(p -> {
            Response r = decide(p, task(p, form), "APPROVE", null);
            assertThat(r.status()).as("%s", r.body()).isEqualTo(204);
        });
    }

    /** 測試程式對這張單據回覆通過。 */
    protected void programPasses(long form) {
        program.responses.put(form, new ProgramResponse(ProgramResult.PASS, "", Map.of()));
    }

    /** 背景工作完成前重複檢查。 */
    protected static void await(BooleanSupplier done) {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).as("等候逾時").isLessThan(end);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    protected void awaitStep(long form, int index, String status) {
        await(() -> step(form, index).path("status").asString().equals(status));
    }

    /** 這張單據的通知，格式為「收件人編號:類型」。 */
    protected List<String> notifications(long form) {
        return jdbc.sql("SELECT recipient_id || ':' || type FROM notification WHERE subject_type = 'FORM' AND subject_id = ? ORDER BY id")
                .param(form).query(String.class).list();
    }

    protected String note(ApiClient recipient, String type) {
        return userId(recipient) + ":" + type;
    }
}
