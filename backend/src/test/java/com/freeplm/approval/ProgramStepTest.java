package com.freeplm.approval;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.form.TestAction;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.ProgramServer;
import com.freeplm.integration.ProgramServer.Received;
import com.freeplm.integration.ProgramServer.Reply;
import com.freeplm.integration.Signatures;
import com.freeplm.integration.WorkflowProgram.ProgramResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

/** 程式關卡、外部程式與異常處理。 */
class ProgramStepTest extends ApprovalFixture {

    private static final String SECRET = "a-shared-secret-0123456789";

    private void respond(long form, ProgramResult result, String message, Map<String, ?> outputs) {
        program.responses.put(form, new ProgramResponse(result, message, outputs));
    }

    /** 送簽後由第一關核准，進入第二關的程式。 */
    private long atProgram(long form) {
        submit(form);
        approve(form, rd1);
        return form;
    }

    // ---- 內建程式 ----

    @Test
    void passMovesOn() {
        Map<String, Object> p = programStep();
        long id = createForm(typeWith(rdStep("ANY"), p, when(qaStep(), "ALL", addApproval(p))));
        respond(id, ProgramResult.PASS, "沒有問題", Map.of("cost", 10));
        atProgram(id);
        await(() -> state(id).equals("APPROVED"));
        assertThat(steps(id)).containsExactly("PASSED", "PASSED", "SKIPPED");
        assertThat(step(id, 2).path("note").asString()).contains("「檢查」要求加簽");
        JsonNode call = step(id, 1).path("calls").path(0);
        assertThat(call.path("message").asString()).isEqualTo("沒有問題");
        assertThat(call.path("outputs").path(0).path("label").asString()).isEqualTo("預估成本");
    }

    @Test
    void addApprovalActivatesLaterStep() {
        Map<String, Object> p = programStep();
        long id = createForm(typeWith(rdStep("ANY"), p, when(qaStep(), "ALL", addApproval(p))));
        respond(id, ProgramResult.ADD_APPROVAL, null, Map.of());
        atProgram(id);
        awaitStep(id, 2, "ACTIVE");
        approve(id, qa);
        assertThat(state(id)).isEqualTo("APPROVED");
    }

    @Test
    void addApprovalWithoutLaterStepIsError() {
        long id = createForm(typeWith(rdStep("ANY"), programStep(), qaStep()));
        respond(id, ProgramResult.ADD_APPROVAL, null, Map.of());
        atProgram(id);
        awaitStep(id, 1, "ERROR");
        assertThat(step(id, 1).path("note").asString()).contains("沒有以此為條件的關卡");
        assertThat(steps(id)).containsExactly("PASSED", "ERROR", "WAITING");
        assertThat(notifications(id)).contains(note(admin, "PROGRAM_FAILED")).doesNotContain(note(engineer, "PROGRAM_FAILED"));
        JsonNode errors = admin.get("/api/approvals").body().path("programErrors");
        assertThat(errors.valueStream().filter(e -> e.path("formId").asLong() == id)).hasSize(1);
    }

    @Test
    void programReturnsOrRejects() {
        long type = typeWith(rdStep("ANY"), programStep());
        long returned = createForm(type);
        respond(returned, ProgramResult.RETURN, "料號重複", Map.of());
        atProgram(returned);
        await(() -> state(returned).equals("DRAFT"));
        assertThat(jdbc.sql("SELECT message FROM notification WHERE subject_id = ? AND type = 'FORM_RETURNED'").param(returned)
                .query(String.class).single()).contains("檢查", "料號重複");
        respond(returned, ProgramResult.PASS, null, Map.of());
        atProgram(returned);
        await(() -> state(returned).equals("APPROVED"));
        assertThat(program.calls.get(returned)).as("重送時程式重新執行").hasValue(2);

        long rejected = createForm(type);
        respond(rejected, ProgramResult.REJECT, null, Map.of());
        atProgram(rejected);
        await(() -> state(rejected).equals("REJECTED"));
    }

    @Test
    void outputValueDecidesNextStep() {
        Map<String, Object> p = programStep();
        long type = typeWith(p, rdStep("ANY"), when(qaStep(), "ALL", costOver(p, "100000")));
        long cheap = createForm(type);
        respond(cheap, ProgramResult.PASS, null, Map.of("cost", 100000));
        long expensive = createForm(type);
        respond(expensive, ProgramResult.PASS, null, Map.of("cost", 100000.5));
        long missing = createForm(type);
        respond(missing, ProgramResult.PASS, null, Map.of("cost", "很多"));
        submit(cheap);
        submit(expensive);
        submit(missing);
        awaitStep(cheap, 1, "ACTIVE");
        approve(cheap, rd1);
        assertThat(steps(cheap)).containsExactly("PASSED", "PASSED", "SKIPPED");
        awaitStep(expensive, 1, "ACTIVE");
        approve(expensive, rd1);
        assertThat(steps(expensive)).containsExactly("PASSED", "PASSED", "ACTIVE");
        awaitStep(missing, 0, "ERROR");
        assertThat(step(missing, 0).path("note").asString()).contains("沒有回傳後續關卡需要的「預估成本」");
    }

    @Test
    void failedActionAfterProgramBecomesError() {
        long type = publishedType();
        configure(type, c -> items(c, "actions").add(Map.of("event", "APPROVE", "handler", TestAction.CODE, "settings",
                Map.of("note", "核准動作", "fail", true))));
        publishFlow(type, rdStep("ANY"), programStep());
        long id = createForm(type);
        respond(id, ProgramResult.PASS, null, Map.of());
        atProgram(id);
        awaitStep(id, 1, "ERROR");
        assertThat(step(id, 1).path("note").asString()).contains("後續處理失敗：動作失敗");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        assertThat(jdbc.sql("SELECT count(*) FROM doc_comment WHERE form_id = ?").param(id).query(Long.class).single()).isZero();
        assertThat(notifications(id)).contains(note(admin, "PROGRAM_FAILED"));
    }

    // ---- 異常處理 ----

    private long failing() {
        long id = createForm(typeWith(rdStep("ANY"), programStep()));
        atProgram(id);
        awaitStep(id, 1, "ERROR");
        return id;
    }

    private Response resolve(ApiClient by, long step, String result, String reason) {
        return by.post("/api/approval-steps/" + step + "/resolve", Map.of("result", result, "reason", reason));
    }

    @Test
    void failureNeverPassesAutomatically() {
        long id = failing();
        assertThat(program.calls.get(id)).as("重試後才標示異常").hasValue(3);
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        long step = step(id, 1).path("id").asLong();
        assertThat(engineer.post("/api/approval-steps/" + step + "/retry", null).status()).isEqualTo(403);
        assertThat(resolve(engineer, step, "PASS", "x").status()).isEqualTo(403);
        assertThat(resolve(admin, step, "PASS", "  ").status()).as("原因必填").isEqualTo(400);
        assertThat(resolve(admin, step, "ADD_APPROVAL", "x").code()).isEqualTo("no_added_step");

        respond(id, ProgramResult.PASS, null, Map.of());
        assertThat(admin.post("/api/approval-steps/" + step + "/retry", null).status()).isEqualTo(204);
        await(() -> state(id).equals("APPROVED"));
        assertThat(step(id, 1).path("calls")).as("保留失敗的紀錄").hasSize(2);
        assertThat(admin.post("/api/approval-steps/" + step + "/retry", null).code()).isEqualTo("not_error");
    }

    @Test
    void adminResolvesWithReason() {
        long id = failing();
        long step = step(id, 1).path("id").asLong();
        assertThat(resolve(admin, step, "PASS", "已電話確認").status()).isEqualTo(204);
        assertThat(state(id)).isEqualTo("APPROVED");
        JsonNode call = step(id, 1).path("calls").path(0);
        assertThat(call.path("resolveReason").asString()).isEqualTo("已電話確認");
        assertThat(call.path("status").asString()).as("保留失敗的狀態").isEqualTo("FAILED");
        long returned = failing();
        assertThat(resolve(admin, step(returned, 1).path("id").asLong(), "RETURN", "請修正").status()).isEqualTo(204);
        assertThat(state(returned)).isEqualTo("DRAFT");
    }

    @Test
    void applicantCannotResolveOwnForm() {
        ApiClient both = loginAs("ADMIN", "RD_ENGINEER");
        member(productId, both, "RD_MEMBER");
        long type = typeWith(rdStep("ANY"), programStep());
        long id = created(create(both, type, Map.of())).path("form").path("id").asLong();
        assertThat(both.post("/api/forms/" + id + "/submit", null).status()).isEqualTo(200);
        approve(id, rd1);
        awaitStep(id, 1, "ERROR");
        assertThat(approval(both, id).path("canResolve").asBoolean()).isFalse();
        assertThat(approval(admin, id).path("canResolve").asBoolean()).isTrue();
        assertThat(resolve(both, step(id, 1).path("id").asLong(), "PASS", "自己判定").code()).isEqualTo("self_approval");
    }

    @Test
    void manualResultRequiresLaterApprovalWhenOutputUnknown() {
        Map<String, Object> p = programStep();
        long id = createForm(typeWith(p, rdStep("ANY"), when(qaStep(), "ALL", costOver(p, "100000"))));
        submit(id);
        awaitStep(id, 0, "ERROR");
        assertThat(resolve(admin, step(id, 0).path("id").asLong(), "PASS", "人工確認").status()).isEqualTo(204);
        approve(id, rd1);
        assertThat(steps(id)).as("沒有數值時不可略過加簽").containsExactly("PASSED", "PASSED", "ACTIVE");
    }

    // ---- 外部程式 ----

    private Map<String, Object> endpoint(String url, int maxAttempts) {
        return new HashMap<>(Map.of("name", unique("外部程式"), "url", url, "secret", SECRET, "timeoutSeconds", 1,
                "maxAttempts", maxAttempts, "outputs", List.of(Map.of("key", "stock", "label", "庫存", "type", "NUMBER")), "active", true));
    }

    private Map<String, Object> externalStep(String url, int maxAttempts, String waitMode) {
        long id = created(admin.post("/api/settings/programs", endpoint(url, maxAttempts))).path("id").asLong();
        return new HashMap<>(Map.of("key", unique("x"), "name", "外部檢查", "kind", "PROGRAM", "endpointId", id, "waitMode", waitMode,
                "dueDays", 2));
    }

    @Test
    void registersPrograms() {
        String url = "http://" + ProgramServer.host() + "/check";
        assertThat(engineer.get("/api/settings/programs").status()).isEqualTo(403);
        Map<String, Object> body = endpoint(url, 3);
        Response r = admin.post("/api/settings/programs", body);
        long id = created(r).path("id").asLong();
        assertThat(r.body().toString()).doesNotContain(SECRET);
        assertThat(admin.get("/api/settings/programs").body().toString()).doesNotContain(SECRET, "secretEncrypted");
        assertThat(jdbc.sql("SELECT secret_encrypted FROM webhook_endpoint WHERE id = ?").param(id).query(String.class).single())
                .doesNotContain(SECRET);
        assertThat(admin.post("/api/settings/programs", body).code()).isEqualTo("duplicate_name");
        for (String bad : List.of("http://169.254.169.254/latest", "http://127.0.0.1:1/", "ftp://" + ProgramServer.host() + "/", "not a url",
                "http://user:pass@" + ProgramServer.host() + "/")) {
            assertThat(errorFields(admin.post("/api/settings/programs", endpoint(bad, 1)))).as(bad).containsExactly("url");
        }
        body.remove("secret");
        assertThat(admin.post("/api/settings/programs", new HashMap<>(Map.copyOf(withName(body)))).code()).isEqualTo("secret_required");
        String before = secret(id);
        body.put("version", 1);
        body.put("timeoutSeconds", 5);
        assertThat(admin.put("/api/settings/programs/" + id, body).body().path("timeoutSeconds").asInt()).isEqualTo(5);
        assertThat(secret(id)).as("沒有輸入時沿用").isEqualTo(before);
        assertThat(admin.put("/api/settings/programs/" + id, body).code()).isEqualTo("stale_version");
        body.put("version", 2);
        body.put("secret", "another-secret-0123456789");
        assertThat(admin.put("/api/settings/programs/" + id, body).status()).isEqualTo(200);
        assertThat(secret(id)).isNotEqualTo(before);
        assertThat(jdbc.sql("SELECT string_agg(after_data::text, ' ') FROM audit_log WHERE subject_type = 'PROGRAM' AND subject_id = ?")
                .param(id).query(String.class).single()).contains("secretChanged").doesNotContain("0123456789");
    }

    private Map<String, Object> withName(Map<String, Object> body) {
        Map<String, Object> copy = new HashMap<>(body);
        copy.put("name", unique("外部程式"));
        return copy;
    }

    private String secret(long id) {
        return jdbc.sql("SELECT secret_encrypted FROM webhook_endpoint WHERE id = ?").param(id).query(String.class).single();
    }

    @Test
    void callsExternalProgramWithSignature() {
        String path = "/" + unique("ok");
        String url = ProgramServer.serve(path, n -> Reply.ok("{\"result\":\"PASS\",\"message\":\"庫存足夠\",\"outputs\":{\"stock\":12}}"));
        long id = createForm(typeWith(rdStep("ANY"), externalStep(url, 3, "IMMEDIATE")));
        atProgram(id);
        await(() -> state(id).equals("APPROVED"));
        Received sent = ProgramServer.received(path).get(0);
        assertThat(sent.signature()).isEqualTo(Signatures.sign(SECRET, sent.timestamp(), sent.body()));
        JsonNode body = json.readTree(sent.body());
        assertThat(body.path("formNumber").asString()).isEqualTo(form(admin, id).path("form").path("formNumber").asString());
        assertThat(UUID.fromString(body.path("callId").asString())).isNotNull();
        assertThat(step(id, 1).path("calls").path(0).path("outputs").path(0).path("value").asString()).isEqualTo("12");
    }

    @Test
    void retriesWithSameIdThenFails() {
        String path = "/" + unique("slow");
        // 第一次逾時、第二次錯誤、第三次轉址
        String url = ProgramServer.serve(path, n -> {
            if (n == 1) {
                Thread.sleep(1500);
            }
            return n == 2 ? new Reply(500, "", Map.of()) : new Reply(302, "", Map.of("Location", "/elsewhere"));
        });
        long id = createForm(typeWith(rdStep("ANY"), externalStep(url, 3, "IMMEDIATE")));
        atProgram(id);
        await(() -> step(id, 1).path("calls").path(0).path("lastError").asString("").contains("超過 1 秒"));
        awaitStep(id, 1, "ERROR");
        assertThat(step(id, 1).path("note").asString()).contains("HTTP 302", "已嘗試 3 次");
        assertThat(ProgramServer.received(path)).hasSize(3).extracting(r -> json.readTree(r.body()).path("callId").asString())
                .containsOnly(callId(id));
        assertThat(ProgramServer.received("/elsewhere")).as("不跟隨轉址").isEmpty();
        assertThat(state(id)).isEqualTo("IN_REVIEW");
    }

    @Test
    void rejectsUnreadableResultAndDisabledProgram() {
        String url = ProgramServer.serve("/" + unique("bad"), n -> Reply.ok("{\"result\":\"OK\"}"));
        Map<String, Object> step = externalStep(url, 1, "IMMEDIATE");
        long type = typeWith(rdStep("ANY"), step);
        long id = createForm(type);
        atProgram(id);
        awaitStep(id, 1, "ERROR");
        assertThat(step(id, 1).path("note").asString()).contains("無法識別");
        jdbc.sql("UPDATE webhook_endpoint SET active = false WHERE id = ?").param(step.get("endpointId")).update();
        long second = createForm(type);
        atProgram(second);
        awaitStep(second, 1, "ERROR");
        assertThat(step(second, 1).path("note").asString()).contains("已停用");
    }

    private String callId(long form) {
        return jdbc.sql("""
                SELECT c.correlation_id::text FROM program_call c JOIN approval_step s ON s.id = c.step_id
                JOIN approval_instance i ON i.id = s.instance_id WHERE i.form_id = ? ORDER BY c.id DESC LIMIT 1
                """).param(form).query(String.class).single();
    }

    private int callback(String callId, String body, long timestamp, String secret) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            return mvc.perform(MockMvcRequestBuilders.post(URI.create("/api/program-callbacks/" + callId)).contentType(MediaType.APPLICATION_JSON)
                    .content(bytes).header(Signatures.TIMESTAMP, String.valueOf(timestamp))
                    .header(Signatures.SIGNATURE, Signatures.sign(secret, String.valueOf(timestamp), bytes))).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int callback(String callId, String result) {
        return callback(callId, body(callId, result), Instant.now().getEpochSecond(), SECRET);
    }

    private static String body(String callId, String result) {
        return "{\"callId\":\"" + callId + "\",\"result\":\"" + result + "\"}";
    }

    /** 等待回呼中的單據。 */
    private long waiting() {
        String url = ProgramServer.serve("/" + unique("cb"), n -> new Reply(202, "", Map.of()));
        long id = createForm(typeWith(rdStep("ANY"), externalStep(url, 2, "CALLBACK")));
        atProgram(id);
        await(() -> step(id, 1).path("calls").path(0).path("status").asString().equals("WAITING"));
        return id;
    }

    @Test
    void acceptsSignedCallbackOnce() throws Exception {
        long id = waiting();
        String call = callId(id);
        long now = Instant.now().getEpochSecond();
        assertThat(callback(call, body(call, "PASS"), now, "wrong-secret-0123456789")).isEqualTo(401);
        assertThat(callback(call, body(call, "PASS"), now - 301, SECRET)).as("超過 5 分鐘").isEqualTo(401);
        assertThat(callback(call, body(UUID.randomUUID().toString(), "PASS"), now, SECRET)).as("其他呼叫的內容").isEqualTo(401);
        assertThat(callback(UUID.randomUUID().toString(), body(call, "PASS"), now, SECRET)).isEqualTo(401);
        assertThat(callback(call, "UNKNOWN")).isEqualTo(422);
        assertThat(anonymous().exchange(org.springframework.http.HttpMethod.POST, "/api/program-callbacks/" + call, Map.of(), false).status())
                .as("沒有簽章").isEqualTo(401);
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Integer> statuses = new ArrayList<>();
            for (var f : pool.invokeAll(java.util.Collections.nCopies(4, (Callable<Integer>) () -> callback(call, "PASS")))) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsOnly(204);
        } finally {
            pool.shutdown();
        }
        assertThat(state(id)).isEqualTo("APPROVED");
        assertThat(notifications(id)).as("只處理一次").containsOnlyOnce(note(engineer, "FORM_APPROVED"));
    }

    @Test
    void ignoresCallbackAfterWithdraw() {
        long id = waiting();
        String call = callId(id);
        assertThat(engineer.post("/api/forms/" + id + "/withdraw", null).status()).isEqualTo(200);
        assertThat(callback(call, "PASS")).isEqualTo(409);
        assertThat(state(id)).isEqualTo("DRAFT");
    }

    @Test
    void missingCallbackBecomesError() {
        long id = waiting();
        String call = callId(id);
        jdbc.sql("UPDATE program_call SET deadline_at = now() - interval '1 minute' WHERE correlation_id = ?::uuid").param(call).update();
        awaitStep(id, 1, "ERROR");
        assertThat(step(id, 1).path("note").asString()).contains("沒有收到回呼");
        assertThat(callback(call, "PASS")).as("標示異常後不再接受").isEqualTo(409);
        assertThat(resolve(admin, step(id, 1).path("id").asLong(), "PASS", "已確認").status()).isEqualTo(204);
        assertThat(callback(call, "REJECT")).as("人工判定後不再接受").isEqualTo(409);
        assertThat(state(id)).isEqualTo("APPROVED");
    }

    @Test
    void resumesCallInterruptedByRestart() {
        String path = "/" + unique("restart");
        String url = ProgramServer.serve(path, n -> Reply.ok("{\"result\":\"PASS\"}"));
        long id = createForm(typeWith(rdStep("ANY"), externalStep(url, 3, "IMMEDIATE")));
        submit(id);
        // 模擬已取出但尚未完成時系統停止：同一交易內改為已取出，再改為到期
        transactions.executeWithoutResult(t -> {
            approve(id, rd1);
            jdbc.sql("""
                    UPDATE program_call SET attempts = 1, next_attempt_at = now() + interval '1 hour' WHERE step_id IN
                    (SELECT s.id FROM approval_step s JOIN approval_instance i ON i.id = s.instance_id WHERE i.form_id = ?)
                    """).param(id).update();
        });
        String call = callId(id);
        assertThat(ProgramServer.received(path)).isEmpty();
        jdbc.sql("UPDATE program_call SET next_attempt_at = now() WHERE correlation_id = ?::uuid").param(call).update();
        await(() -> state(id).equals("APPROVED"));
        assertThat(ProgramServer.received(path)).hasSize(1);
        assertThat(json.readTree(ProgramServer.received(path).get(0).body()).path("callId").asString()).isEqualTo(call);
    }
}
