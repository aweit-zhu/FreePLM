package com.freeplm.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.change.ChangeFixture;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 各事件的收件人、逾期提醒與通知清單。申請人為 engineer。 */
class NotificationTest extends ChangeFixture {

    @Autowired
    ReminderJob reminders;
    @Autowired
    BrokenChannel broken;

    private List<String> of(ApiClient user, String type) {
        return jdbc.sql("SELECT message FROM notification WHERE recipient_id = ? AND type = ? ORDER BY id").params(userId(user), type)
                .query(String.class).list();
    }

    private JsonNode inbox(ApiClient user, String query) {
        return user.get("/api/notifications" + query).body();
    }

    private long unread(ApiClient user) {
        return user.get("/api/notifications/unread-count").body().path("count").asLong();
    }

    private Response comment(ApiClient by, long form, String body) {
        return by.post("/api/forms/" + form + "/comments", Map.of("body", body));
    }

    private void delegate(ApiClient from, ApiClient to) {
        jdbc.sql("INSERT INTO approval_delegation (delegator_id, delegate_id, start_date, end_date) VALUES (?, ?, ?, ?)")
                .params(userId(from), userId(to), today(), today()).update();
    }

    // ---- 收件人 ----

    @Test
    void releaseNotifiesTeamExceptApplicant() {
        long part = createPart(name());
        long form = form("IC", Map.of());
        add(form, "PART", part, "RELEASE");
        releaseForm(form);
        assertThat(notifications(form)).contains(note(engineer, "FORM_APPROVED"), note(rd2, "FORM_RELEASED"), note(lead, "FORM_RELEASED"))
                .doesNotContain(note(engineer, "FORM_RELEASED"));
        assertThat(of(rd2, "FORM_RELEASED")).singleElement().asString().contains(number(part), "起生效");
    }

    @Test
    void commentNotifiesPeopleInvolved() {
        long form = submitted(rdStep("ANY"), qaStep());
        assertThat(comment(rd1, form, "這個料件有替代方案嗎？").status()).isEqualTo(201);
        assertThat(of(engineer, "FORM_COMMENTED")).singleElement().asString().contains("這個料件有替代方案嗎？");
        assertThat(of(rd1, "FORM_COMMENTED")).as("留言的人").isEmpty();
        assertThat(of(rd2, "FORM_COMMENTED")).as("目前的簽核人").hasSize(1);
        assertThat(of(qa, "FORM_COMMENTED")).as("還沒輪到的簽核人").isEmpty();
        comment(engineer, form, "有，" + "長".repeat(200));
        assertThat(of(rd1, "FORM_COMMENTED")).singleElement().asString().endsWith("…").hasSizeLessThan(200);
        assertThat(step(form, 0).path("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void forcedCancelNotifiesHolder() {
        long part = createPart(name());
        ok(act(engineer, "PART", part, "checkout", null));
        assertThat(act(lead, "PART", part, "force-cancel", Map.of("reason", "請假中")).status()).isEqualTo(204);
        assertThat(of(engineer, "CHECKOUT_CANCELLED")).singleElement().asString().contains(number(part), "請假中");
        assertThat(inbox(engineer, "").path("items").get(0).path("subjectType").asString()).isEqualTo("PART");
        assertThat(inbox(engineer, "").path("items").get(0).path("subjectId").asLong()).isEqualTo(part);
        assertThat(of(lead, "CHECKOUT_CANCELLED")).isEmpty();
    }

    // ---- 通知清單 ----

    @Test
    void readsOnlyOwnNotifications() {
        long form = submitted(rdStep("ANY"));
        JsonNode first = inbox(rd1, "?unread=true").path("items").get(0);
        long id = first.path("id").asLong();
        assertThat(first.path("subjectId").asLong()).isEqualTo(form);
        assertThat(unread(rd1)).isEqualTo(1);
        assertThat(inbox(engineer, "").path("items").valueStream().noneMatch(n -> n.path("id").asLong() == id)).isTrue();
        assertThat(engineer.put("/api/notifications/" + id + "/read", null).status()).as("不能處理他人的通知").isEqualTo(404);
        engineer.put("/api/notifications/read?upTo=" + Long.MAX_VALUE, null);
        assertThat(unread(rd1)).isEqualTo(1);

        assertThat(rd1.put("/api/notifications/" + id + "/read", null).status()).isEqualTo(204);
        assertThat(unread(rd1)).isZero();
        assertThat(inbox(rd1, "?unread=true").path("items")).isEmpty();
        assertThat(inbox(rd1, "").path("items").get(0).path("readAt").isNull()).isFalse();

        comment(engineer, form, "一");
        long last = inbox(rd1, "").path("items").get(0).path("id").asLong();
        comment(engineer, form, "二");
        assertThat(rd1.put("/api/notifications/read?upTo=" + last, null).status()).isEqualTo(204);
        assertThat(unread(rd1)).as("之後收到的仍為未讀").isEqualTo(1);
    }

    @Test
    void otherChannelFailureIsIgnored() {
        long form = submitted(rdStep("ANY"));
        assertThat(unread(rd1)).isEqualTo(1);
        assertThat(broken.received).filteredOn(n -> n.subjectId() != null && n.subjectId() == form)
                .extracting(NotificationChannel.Notification::recipientId).containsExactlyInAnyOrder(userId(rd1), userId(rd2));
    }

    // ---- 逾期提醒 ----

    /** 在同一天重複執行。 */
    private void remind() {
        reminders.run();
        reminders.run();
    }

    @Test
    void overdueApprovalRemindsAssigneeAndDelegateOncePerDay() {
        ApiClient deputy = loginAs("VIEWER");
        delegate(rd1, deputy);
        delegate(rd2, engineer);
        long form = submitted(rdStep("ALL"), qaStep());
        remind();
        assertThat(of(rd1, "WORK_OVERDUE")).as("還在期限內").isEmpty();

        int due = jdbc.sql("SELECT s.due_days FROM approval_step s JOIN approval_instance i ON i.id = s.instance_id WHERE i.form_id = ? AND s.step_no = 1")
                .param(form).query(Integer.class).single();
        started(form, due);
        remind();
        assertThat(of(rd1, "WORK_OVERDUE")).as("期限當天").isEmpty();
        started(form, due + 1);
        remind();
        for (ApiClient u : List.of(rd1, rd2, deputy)) {
            assertThat(of(u, "WORK_OVERDUE")).singleElement().asString().contains("已逾期", today().minusDays(1).toString());
        }
        assertThat(of(engineer, "WORK_OVERDUE")).as("代理人是申請人時不能代簽").isEmpty();
        assertThat(of(qa, "WORK_OVERDUE")).as("還沒輪到").isEmpty();

        // 隔天仍未處理時再提醒一次
        jdbc.sql("UPDATE notification SET dedup_key = replace(dedup_key, ?, ?) WHERE recipient_id = ?")
                .params(today().toString(), today().minusDays(1).toString(), userId(rd1)).update();
        remind();
        assertThat(of(rd1, "WORK_OVERDUE")).hasSize(2);
        approve(form, rd1, rd2);
        jdbc.sql("UPDATE notification SET dedup_key = NULL WHERE recipient_id = ?").param(userId(rd1)).update();
        remind();
        assertThat(of(rd1, "WORK_OVERDUE")).as("簽核後不再提醒").hasSize(2);
    }

    private void started(long form, int daysAgo) {
        jdbc.sql("UPDATE approval_step SET started_at = now() - ? * interval '1 day' WHERE started_at IS NOT NULL AND instance_id IN "
                + "(SELECT id FROM approval_instance WHERE form_id = ?)").params(daysAgo, form).update();
    }

    @Test
    void overdueAdoptionRemindsOncePerForm() {
        ApiClient owner = loginAs("RD_ENGINEER");
        member(productId, owner, "RD_MEMBER");
        long child = released(createPart(name()));
        for (int i = 0; i < 2; i++) {
            long bom = bom(released(make(productId)), lines(child));
            long form = form(owner, "BA", Map.of());
            created(tryAdd(owner, form, "BOM", bom, "RELEASE"));
            ok(owner.post("/api/forms/" + form + "/submit", null));
            approve(form, rd1, qa);
        }
        long form = form("IC", Map.of());
        add(form, "PART", child, "REVISE");
        editPart(child, name());
        submit(form);
        approve(form, rd1, qa);
        assertThat(owner.get("/api/adoptions").body().get(0).path("overdue").asBoolean()).isFalse();
        assertThat(LocalDate.parse(owner.get("/api/adoptions").body().get(0).path("dueDate").asString())).isEqualTo(today().plusDays(3));
        remind();
        assertThat(of(owner, "WORK_OVERDUE")).isEmpty();
        jdbc.sql("UPDATE adoption_confirm SET created_at = now() - interval '4 days' WHERE form_id = ?").param(form).update();
        remind();
        assertThat(of(owner, "WORK_OVERDUE")).as("兩份 BOM 合併提醒").singleElement().asString().contains("採用確認已逾期");
        assertThat(owner.get("/api/adoptions").body().get(0).path("overdue").asBoolean()).isTrue();
    }
}
