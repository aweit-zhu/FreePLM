package com.freeplm.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.approval.ApprovalFixture;
import com.freeplm.form.TestAction;
import com.freeplm.integration.ProgramServer;
import com.freeplm.integration.ProgramServer.Received;
import com.freeplm.integration.ProgramServer.Reply;
import com.freeplm.integration.Signatures;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 單據事件完成後的外部呼叫、重試與重送。 */
class WebhookTest extends ApprovalFixture {

    private static final String SECRET = "a-shared-secret-0123456789";

    private String path;

    @BeforeEach
    void newPath() {
        path = "/" + unique("hook");
    }

    private Map<String, Object> program(int maxAttempts, ProgramServer.Handler handler) {
        return new HashMap<>(Map.of("name", unique("外部程式"), "url", ProgramServer.serve(path, handler), "secret", SECRET,
                "timeoutSeconds", 1, "maxAttempts", maxAttempts, "outputs", List.of(), "active", true));
    }

    private long register(int maxAttempts, ProgramServer.Handler handler) {
        return created(admin.post("/api/settings/programs", program(maxAttempts, handler))).path("id").asLong();
    }

    private static Map<String, Object> call(String event, long endpointId) {
        return new HashMap<>(Map.of("event", event, "endpointId", endpointId));
    }

    @SafeVarargs
    private long typeCalling(Map<String, Object>... actions) {
        long type = publishedType(field("客戶", "TEXT"));
        configure(type, c -> items(c, "actions").addAll(List.of(actions)));
        return type;
    }

    private JsonNode deliveries(long form) {
        String number = form(admin, form).path("form").path("formNumber").asString();
        return admin.get("/api/settings/program-deliveries?keyword=" + number.toLowerCase()).body().path("items");
    }

    private JsonNode awaitDelivery(long form, String status) {
        await(() -> deliveries(form).path(0).path("status").asString().equals(status));
        return deliveries(form).path(0);
    }

    private Response resend(ApiClient by, long id, String reason) {
        return by.post("/api/settings/program-deliveries/" + id + "/resend", Map.of("reason", reason));
    }

    private static List<Received> received(String path) {
        return List.copyOf(ProgramServer.received(path));
    }

    // ---- 送出 ----

    @Test
    void callsAfterApprovalWithSignature() throws Exception {
        long type = typeCalling(call("APPROVE", register(3, n -> Reply.ok(""))));
        long id = created(create(engineer, type, Map.of(key(type, "客戶"), "甲公司"))).path("form").path("id").asLong();
        submit(id);
        assertThat(deliveries(id)).as("核准前不呼叫").isEmpty();
        approve(id, rd1);
        JsonNode delivery = awaitDelivery(id, "SUCCEEDED");
        assertThat(delivery.path("responseCode").asInt()).isEqualTo(200);
        assertThat(delivery.path("attempts").asInt()).isEqualTo(1);
        assertThat(received(path)).hasSize(1);
        Received sent = received(path).get(0);
        assertThat(sent.signature()).isEqualTo(Signatures.sign(SECRET, sent.timestamp(), sent.body()));
        JsonNode body = json.readTree(sent.text());
        assertThat(body.path("eventId").asString()).isEqualTo(delivery.path("eventId").asString());
        assertThat(body.path("event").asString()).isEqualTo("APPROVE");
        assertThat(body.path("state").asString()).as("內容為完成後的狀態").isEqualTo("已核准");
        assertThat(body.path("attributes").path(0).path("text").asString()).isEqualTo("甲公司");
        // 欄位順序不影響內容
        assertThat(admin.get("/api/settings/program-deliveries/" + delivery.path("id").asLong()).body().path("payload")).isEqualTo(body);
    }

    @Test
    void eachEventCallsItsOwnPrograms() {
        long endpoint = register(1, n -> Reply.ok(""));
        long type = typeCalling(call("SUBMIT", endpoint), call("RETURN", endpoint), call("REJECT", endpoint), call("CLOSE", endpoint));
        long id = submit(createForm(type));
        assertThat(decide(rd1, task(rd1, id), "RETURN", "請補充").status()).isEqualTo(204);
        submit(id);
        assertThat(decide(rd1, task(rd1, id), "REJECT", "不需要").status()).isEqualTo(204);
        long passed = submit(createForm(type));
        approve(passed, rd1);
        assertThat(events(id)).containsExactly("SUBMIT", "RETURN", "SUBMIT", "REJECT");
        assertThat(events(passed)).as("核准後直接完成").containsExactly("SUBMIT", "CLOSE");
        await(() -> received(path).size() == 6);
    }

    private List<String> events(long form) {
        List<String> events = new ArrayList<>(deliveries(form).valueStream().map(d -> d.path("event").asString()).toList());
        // 清單由新到舊
        Collections.reverse(events);
        return events;
    }

    @Test
    void failedActionLeavesNoDelivery() {
        long type = typeCalling(call("APPROVE", register(1, n -> Reply.ok(""))),
                new HashMap<>(Map.of("event", "APPROVE", "handler", TestAction.CODE, "settings", Map.of("note", "x", "fail", true))));
        long id = submit(createForm(type));
        assertThat(decide(rd1, task(rd1, id), "APPROVE", null).code()).isEqualTo("test_failed");
        assertThat(state(id)).isEqualTo("IN_REVIEW");
        assertThat(deliveries(id)).isEmpty();
    }

    // ---- 失敗與重送 ----

    @Test
    void failureKeepsFormApprovedAndResendUsesSameId() throws Exception {
        List<Integer> down = new ArrayList<>(List.of(1));
        long id = submit(createForm(typeCalling(call("APPROVE", register(2, n -> new Reply(down.isEmpty() ? 204 : 503, "", Map.of()))))));
        approve(id, rd1);
        assertThat(state(id)).isEqualTo("APPROVED");
        JsonNode failed = awaitDelivery(id, "FAILED");
        assertThat(state(id)).as("呼叫失敗不影響單據").isEqualTo("APPROVED");
        assertThat(failed.path("attempts").asInt()).isEqualTo(2);
        assertThat(failed.path("responseCode").asInt()).isEqualTo(503);
        assertThat(failed.path("lastError").asString()).contains("HTTP 503", "已嘗試 2 次");
        assertThat(notifications(id)).contains(note(admin, "DELIVERY_FAILED")).doesNotContain(note(engineer, "DELIVERY_FAILED"));

        long delivery = failed.path("id").asLong();
        down.clear();
        assertThat(resend(admin, delivery, " ").status()).as("必須填寫原因").isEqualTo(400);
        assertThat(resend(admin, delivery, "對方已恢復").status()).isEqualTo(200);
        JsonNode done = awaitDelivery(id, "SUCCEEDED");
        assertThat(done.path("eventId").asString()).isEqualTo(failed.path("eventId").asString());
        assertThat(deliveries(id)).hasSize(1);
        List<String> bodies = received(path).stream().map(Received::text).distinct().toList();
        assertThat(received(path)).hasSize(3);
        assertThat(bodies).as("重試與重送的內容相同").hasSize(1);
        JsonNode audit = admin.get("/api/audit-logs?subjectType=FORM&subjectId=" + id + "&action=DELIVERY_RESENT").body();
        assertThat(audit.toString()).contains("對方已恢復", failed.path("eventId").asString());
    }

    @Test
    void timeoutIsRetriedThenSucceeds() {
        long id = submit(createForm(typeCalling(call("APPROVE", register(3, n -> {
            if (n == 1) {
                Thread.sleep(1500);
            }
            return Reply.ok("");
        })))));
        approve(id, rd1);
        JsonNode done = awaitDelivery(id, "SUCCEEDED");
        assertThat(done.path("attempts").asInt()).isEqualTo(2);
        assertThat(done.path("lastError").isNull()).isTrue();
    }

    @Test
    void cannotResendWhileInProgress() {
        long id = submit(createForm(typeCalling(call("APPROVE", register(10, n -> new Reply(500, "", Map.of()))))));
        approve(id, rd1);
        JsonNode retrying = awaitDelivery(id, "RETRYING");
        assertThat(resend(admin, retrying.path("id").asLong(), "再試").code()).isEqualTo("delivery_in_progress");
    }

    @Test
    void deactivatedProgramIsNotCalled() {
        Map<String, Object> body = program(1, n -> Reply.ok(""));
        JsonNode endpoint = created(admin.post("/api/settings/programs", body));
        long id = submit(createForm(typeCalling(call("APPROVE", endpoint.path("id").asLong()))));
        body.remove("secret");
        body.put("active", false);
        body.put("version", endpoint.path("version").asInt());
        assertThat(admin.put("/api/settings/programs/" + endpoint.path("id").asLong(), body).status()).isEqualTo(200);
        approve(id, rd1);
        assertThat(awaitDelivery(id, "FAILED").path("lastError").asString()).contains("已停用");
        assertThat(received(path)).isEmpty();
    }

    // ---- 設定與權限 ----

    @Test
    void publishRequiresUsableProgram() {
        long endpoint = register(1, n -> Reply.ok(""));
        long type = publishedType();
        saveDraft(type, c -> items(c, "actions").addAll(List.of(call("APPROVE", endpoint), call("APPROVE", endpoint),
                call("SUBMIT", 999_999), new HashMap<>(Map.of("event", "REJECT")))));
        Response r = publish(type);
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactly("actions[1].endpointId", "actions[2].endpointId", "actions[3]");
        assertThat(messages(r)).anyMatch(m -> m.contains("重複呼叫")).anyMatch(m -> m.contains("不存在或已停用"));
    }

    @Test
    void builtinTypeKeepsReleaseWhenCallIsAdded() {
        JsonNode dc = admin.get("/api/settings/form-types").body().valueStream().filter(t -> t.path("code").asString().equals("DC"))
                .findFirst().orElseThrow();
        long id = dc.path("id").asLong();
        long endpoint = register(1, n -> Reply.ok(""));
        configure(id, c -> items(c, "actions").add(call("APPROVE", endpoint)));
        JsonNode actions = settings(id).path("published").path("config").path("actions");
        assertThat(actions).hasSize(2);
        assertThat(actions.path(0).path("handler").asString()).isEqualTo("RELEASE");
        assertThat(actions.path(0).path("locked").asBoolean()).isTrue();
        assertThat(actions.path(1).path("endpointId").asLong()).isEqualTo(endpoint);
        assertThat(actions.path(1).path("locked").asBoolean()).isFalse();
        configure(id, c -> items(c, "actions").remove(1));

        JsonNode release = admin.get("/api/settings/form-types/options").body().path("handlers").valueStream()
                .filter(a -> a.path("code").asString().equals("RELEASE")).findFirst().orElseThrow();
        assertThat(release.path("typeCodes").valueStream().map(JsonNode::asString)).contains("IC", "DC", "ECN").doesNotContain("ECR", "PR");
    }

    @Test
    void requiresProgramPermission() {
        for (ApiClient c : List.of(engineer, lead)) {
            assertThat(c.get("/api/settings/program-deliveries").status()).isEqualTo(403);
            assertThat(c.get("/api/settings/form-types/options").status()).isEqualTo(403);
            assertThat(c.get("/api/settings/program-deliveries/1").status()).isEqualTo(403);
            assertThat(resend(c, 1, "x").status()).isEqualTo(403);
        }
        assertThat(admin.get("/api/settings/program-deliveries/999999").status()).isEqualTo(404);
        assertThat(admin.get("/api/settings/program-deliveries?status=FAILED&size=5").status()).isEqualTo(200);
    }
}
