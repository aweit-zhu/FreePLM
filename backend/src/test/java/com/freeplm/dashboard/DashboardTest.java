package com.freeplm.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.change.ChangeFixture;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 個人待辦與變更案件統計。以每個測試自己的產品篩選，不受其他測試的單據影響。 */
class DashboardTest extends ChangeFixture {

    private JsonNode stats(String query) {
        return rd1.get("/api/dashboard/stats?" + query).body();
    }

    private JsonNode stats() {
        return stats("productId=" + productId);
    }

    private static JsonNode type(JsonNode stats, String code) {
        return stats.path("types").valueStream().filter(t -> t.path("typeCode").asString().equals(code)).findFirst().orElseThrow();
    }

    private static int count(JsonNode type, String state) {
        return type.path("states").valueStream().filter(s -> s.path("state").asString().equals(state)).mapToInt(s -> s.path("count").asInt()).sum();
    }

    private long listed(String query) {
        return rd1.get("/api/forms?" + query).body().path("total").asLong();
    }

    /** 將這張單據各次送簽往前移，approvedDays 為最後一次送簽到核准的天數，first 為首次送簽到核准的天數。 */
    private void took(long form, double first, double approvedDays) {
        jdbc.sql("UPDATE approval_instance SET submitted_at = finished_at - ? * interval '1 day' WHERE form_id = ? AND status = 'APPROVED'")
                .params(approvedDays, form).update();
        jdbc.sql("UPDATE approval_instance SET submitted_at = (SELECT max(finished_at) FROM approval_instance WHERE form_id = ?) - ? * interval '1 day' "
                + "WHERE form_id = ? AND round_no = 1").params(form, first, form).update();
    }

    private long released() {
        long form = form("IC", Map.of());
        add(form, "PART", createPart(name()), "RELEASE");
        releaseForm(form);
        return form;
    }

    // ---- 待辦 ----

    @Test
    void listsOwnWorkWithOverdueFirst() {
        long recent = submitted(rdStep("ANY"));
        long late = submitted(rdStep("ANY"));
        jdbc.sql("UPDATE approval_step SET started_at = now() - interval '400 days' WHERE instance_id IN (SELECT id FROM approval_instance WHERE form_id = ?)")
                .param(late).update();
        JsonNode work = rd1.get("/api/dashboard/work").body();
        assertThat(work.valueStream().map(w -> w.path("subjectId").asLong())).containsExactly(late, recent);
        assertThat(work.valueStream().map(w -> w.path("overdue").asBoolean())).containsExactly(true, false);
        assertThat(work.valueStream().map(w -> w.path("kind").asString())).containsOnly("APPROVAL");

        long part = createPart(name());
        ok(act(engineer, "PART", part, "checkout", null));
        JsonNode mine = engineer.get("/api/dashboard/work").body();
        assertThat(mine.valueStream().filter(w -> w.path("kind").asString().equals("CHECKOUT")).map(w -> w.path("subjectId").asLong()))
                .containsExactly(part);
        assertThat(mine.valueStream().filter(w -> w.path("kind").asString().equals("FORM")).map(w -> w.path("subjectId").asLong()))
                .as("自己提出且進行中的單據").containsExactlyInAnyOrder(recent, late);
        approve(late, rd1);
        assertThat(rd1.get("/api/dashboard/work").body()).hasSize(1);
    }

    @Test
    void delegateSeesDelegatedWork() {
        jdbc.sql("INSERT INTO approval_delegation (delegator_id, delegate_id, start_date, end_date) VALUES (?, ?, ?, ?)")
                .params(userId(rd1), userId(qa), today(), today()).update();
        submitted(rdStep("ANY"));
        assertThat(qa.get("/api/dashboard/work").body().path(0).path("note").asString()).contains("代 ");
    }

    // ---- 統計 ----

    @Test
    void averageStartsAtFirstSubmission() {
        JsonNode empty = stats();
        assertThat(empty.path("averageDays").isNull()).as("沒有資料時不是 0").isTrue();
        assertThat(empty.path("types")).isEmpty();
        assertThat(empty.path("months")).hasSize(12);

        long first = released();
        took(first, 2, 2);
        long second = form("IC", Map.of());
        add(second, "PART", createPart(name()), "RELEASE");
        submit(second);
        ok204(decide(rd1, task(rd1, second), "RETURN", "請補充"));
        submit(second);
        assertThat(type(stats(), "IC").path("approved").asInt()).as("尚未核准的不計入").isEqualTo(1);
        approve(second, rd1, qa);
        took(second, 4, 1);

        JsonNode stats = stats();
        assertThat(stats.path("averageDays").asDouble()).as("退回重送由首次送簽起算").isCloseTo(3, org.assertj.core.data.Offset.offset(0.01));
        assertThat(type(stats, "IC").path("averageDays").asDouble()).isCloseTo(3, org.assertj.core.data.Offset.offset(0.01));
        assertThat(stats.path("approved").asInt()).isEqualTo(2);

        String yesterday = today().minusDays(1).toString();
        JsonNode before = stats("productId=" + productId + "&from=" + today().minusDays(30) + "&to=" + yesterday);
        assertThat(before.path("averageDays").isNull()).as("期間內沒有核准的單據").isTrue();
        assertThat(type(before, "IC").path("averageDays").isNull()).isTrue();
        assertThat(rd1.get("/api/dashboard/stats?from=" + today() + "&to=" + yesterday).code()).isEqualTo("invalid_period");
    }

    private static void ok204(com.freeplm.ApiClient.Response r) {
        assertThat(r.status()).as("%s", r.body()).isEqualTo(204);
    }

    @Test
    void countsMatchFormList() {
        released();
        released();
        long draft = form("IC", Map.of());
        long cancelled = form("IC", Map.of());
        assertThat(engineer.post("/api/forms/" + cancelled + "/cancel", Map.of("reason", "重複")).status()).isLessThan(300);
        // 由其他產品負責，但影響這個產品
        long dedicated = createPart(dedicatedBody(name(), productId));
        long other = form("IC", Map.of());
        jdbc.sql("UPDATE form SET product_id = NULL, project_id = (SELECT id FROM project ORDER BY id LIMIT 1) WHERE id = ? AND EXISTS (SELECT 1 FROM project)")
                .param(other).update();
        add(other, "PART", dedicated, "RELEASE");

        JsonNode ic = type(stats(), "IC");
        long typeId = ic.path("typeId").asLong();
        assertThat(count(ic, "DRAFT")).isEqualTo(2);
        assertThat(count(ic, "RELEASED")).isEqualTo(2);
        for (JsonNode s : ic.path("states")) {
            assertThat(listed("relatedProductId=" + productId + "&typeId=" + typeId + "&state=" + s.path("state").asString()))
                    .as(s.path("label").asString()).isEqualTo(s.path("count").asLong());
        }
        assertThat(draft).isPositive();

        List<JsonNode> months = stats().path("months").valueStream().toList();
        JsonNode current = months.get(11);
        assertThat(current.path("month").asString()).isEqualTo(YearMonth.from(today()).toString());
        assertThat(current.path("created").asInt()).isEqualTo(5);
        assertThat(current.path("closed").asInt()).isEqualTo(3);
        jdbc.sql("UPDATE form SET created_at = created_at - interval '2 years' WHERE id = ?").param(draft).update();
        assertThat(stats().path("months").get(11).path("created").asInt()).as("12 個月以前的不計入趨勢").isEqualTo(4);
    }

    @Test
    void onlyOneScope() {
        assertThat(rd1.get("/api/dashboard/stats?productId=1&projectId=1").code()).isEqualTo("single_scope");
        assertThat(rd1.get("/api/dashboard/stats").status()).isEqualTo(200);
    }
}
