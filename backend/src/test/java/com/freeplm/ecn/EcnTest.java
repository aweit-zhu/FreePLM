package com.freeplm.ecn;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.change.ChangeFixture;
import java.time.LocalDate;
import java.util.HashMap;
import com.freeplm.notification.ReminderJob;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** ECN 的來源 ECR、受影響項目、執行項目與結案。申請人為 engineer，簽核依序為研發主管、品保與文管代表。 */
class EcnTest extends ChangeFixture {

    private static final Map<String, String> REQUEST = Map.of("reason_type", "品質改善", "problem", "主機板過熱", "proposal", "改用散熱較佳的料件",
            "urgency", "一般", "impact_cost", "無", "impact_stock", "無", "impact_schedule", "無", "impact_quality", "無");

    private ApiClient maker;

    @BeforeEach
    void setUpTeam() {
        maker = loginAs("VIEWER");
        member(productId, maker, "MANUFACTURING_REP");
    }

    // ---- 操作 ----

    private void affect(long ecr, String kind, long id, String note) {
        created(engineer.post("/api/ecrs/" + ecr + "/items", Map.of("kind", kind, "id", id, "note", note)));
    }

    /** 影響指定零件的已核准 ECR；沒有指定時使用新零件。 */
    private long ecr(long... parts) {
        long ecr = created(create(engineer, typeId("ECR"), REQUEST)).path("form").path("id").asLong();
        for (long p : parts.length == 0 ? new long[] {createPart(name())} : parts) {
            affect(ecr, "PART", p, "");
        }
        submit(ecr);
        approve(ecr, rd1, qa, maker);
        return ecr;
    }

    private Response tryFrom(ApiClient by, long ecr) {
        return by.post("/api/ecns", Map.of("ecrId", ecr, "title", "改善散熱", "productId", productId, "attributes",
                Map.of("description", "更換料件", "planned_effective_date", today().toString())));
    }

    private long from(long ecr) {
        return created(tryFrom(engineer, ecr)).path("formId").asLong();
    }

    private JsonNode view(ApiClient by, long ecn) {
        return by.get("/api/ecns/" + ecn).body();
    }

    private Response include(ApiClient by, long ecn, long ecr) {
        return by.put("/api/ecns/" + ecn + "/ecrs/" + ecr, null);
    }

    private Response exclude(long ecn, long ecr) {
        return engineer.send(HttpMethod.DELETE, "/api/ecns/" + ecn + "/ecrs/" + ecr, null);
    }

    private Response tryTask(ApiClient by, long ecn, ApiClient assignee) {
        return by.post("/api/ecns/" + ecn + "/tasks", task(assignee, "更新作業指導書"));
    }

    private Map<String, Object> task(ApiClient assignee, String description) {
        return Map.of("description", description, "assigneeId", userId(assignee), "dueDate", today().plusDays(7).toString());
    }

    private long task(long ecn, ApiClient assignee) {
        JsonNode tasks = created(tryTask(engineer, ecn, assignee)).path("tasks");
        return tasks.valueStream().mapToLong(t -> t.path("task").path("id").asLong()).max().orElseThrow();
    }

    private Response complete(ApiClient by, long ecn, long task) {
        return by.post("/api/ecns/" + ecn + "/tasks/" + task + "/complete", Map.of("result", "已更新並公告"));
    }

    private Response close(ApiClient by, long ecn) {
        return by.post("/api/ecns/" + ecn + "/close", null);
    }

    private void release(long ecn) {
        submit(ecn);
        approve(ecn, rd1, qa, qa);
        assertThat(state(ecn)).isEqualTo("RELEASED");
    }

    /** 發行一個新零件的 ECN。 */
    private long releasedEcn(long ecr) {
        long ecn = from(ecr);
        add(ecn, "PART", createPart(name()), "RELEASE");
        release(ecn);
        return ecn;
    }

    private String number(long form, String key) {
        return form(admin, form).path("form").path(key).asString();
    }

    private static String detail(Response r) {
        return r.body().path("detail").asString();
    }

    private static List<Long> ids(JsonNode list, String key) {
        return list.valueStream().map(i -> i.path(key).asLong()).toList();
    }

    private List<Long> search(Map<String, Object> filter) {
        StringBuilder query = new StringBuilder("/api/forms?size=100");
        filter.forEach((k, v) -> query.append('&').append(k).append('=').append(v));
        return admin.get(query.toString()).body().path("items").valueStream().map(r -> r.path("form").path("id").asLong()).toList();
    }

    // ---- 建立與來源 ECR ----

    @Test
    void createdFromApprovedEcr() {
        long part = released(createPart(name()));
        long ecr = ecr(part);
        assertThat(ids(engineer.get("/api/ecns/candidates?keyword=" + number(ecr, "formNumber")).body(), "id")).containsExactly(ecr);
        assertThat(tryFrom(maker, ecr).status()).isEqualTo(403);

        long ecn = from(ecr);
        JsonNode view = view(engineer, ecn);
        assertThat(state(ecn)).isEqualTo("DRAFT");
        assertThat(number(ecn, "formNumber")).matches("ECN-\\d{4}-\\d{4}");
        assertThat(ids(view.path("ecrs"), "id")).containsExactly(ecr);
        assertThat(ids(view.path("suggestions"), "subjectId")).containsExactly(part);
        assertThat(view.path("suggestions").path(0).path("ecrs").asString()).isEqualTo(number(ecr, "formNumber"));
        assertThat(change(ecn).path("items")).as("處理方式由使用者確認").isEmpty();
        assertThat(state(ecr)).isEqualTo("IN_PROGRESS");
        assertThat(engineer.get("/api/ecns/candidates?keyword=" + number(ecr, "formNumber")).body()).isEmpty();

        add(ecn, "PART", part, "REVISE");
        assertThat(view(engineer, ecn).path("suggestions")).isEmpty();
        assertThat(version("PART", part)).isEqualTo("B DRAFT");
    }

    @Test
    void creationNeedsAttributesAndLeavesEcrUntouched() {
        long ecr = ecr();
        Response r = engineer.post("/api/ecns", Map.of("ecrId", ecr, "title", "改善散熱", "productId", productId, "attributes", Map.of()));
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactlyInAnyOrder("attributes.description", "attributes.planned_effective_date");
        assertThat(state(ecr)).isEqualTo("APPROVED");
    }

    @Test
    void submitNeedsEcr() {
        long ecn = form("ECN", Map.of());
        add(ecn, "PART", createPart(name()), "RELEASE");
        Response r = trySubmit(ecn);
        assertThat(r.status()).isEqualTo(422);
        assertThat(codes(r)).containsExactly("ecr_required");
        ok(include(engineer, ecn, ecr()));
        ok(trySubmit(ecn));
    }

    @Test
    void ecrBelongsToOneEcn() {
        long ecr = ecr();
        long first = from(ecr);
        long second = form("ECN", Map.of());
        Response r = include(engineer, second, ecr);
        assertThat(r.code()).isEqualTo("ecr_included");
        assertThat(detail(r)).contains(number(first, "formNumber"));
        assertThat(tryFrom(engineer, ecr).code()).isEqualTo("ecr_included");

        ok(include(engineer, first, ecr()));
        assertThat(view(engineer, first).path("ecrs")).hasSize(2);
        ok(exclude(first, ecr));
        assertThat(state(ecr)).isEqualTo("APPROVED");
        ok(include(engineer, second, ecr));
        assertThat(state(ecr)).isEqualTo("IN_PROGRESS");
        assertThat(exclude(first, ecr).status()).as("已不屬於這張 ECN").isEqualTo(404);
        assertThat(admin.get("/api/audit-logs/subjects/FORM/" + second).body().toString())
                .contains("sourceEcrs", number(ecr, "formNumber"));
    }

    @Test
    void onlyOwnerChangesDraft() {
        long ecr = ecr();
        long ecn = from(ecr);
        add(ecn, "PART", createPart(name()), "RELEASE");
        assertThat(include(lead, ecn, ecr()).code()).isEqualTo("not_owner");
        assertThat(tryTask(lead, ecn, qa).code()).isEqualTo("not_owner");
        submit(ecn);
        assertThat(exclude(ecn, ecr).code()).isEqualTo("not_editable");
        assertThat(tryTask(engineer, ecn, qa).code()).isEqualTo("not_editable");
        assertThat(view(engineer, ecn).path("canPlan").asBoolean()).isFalse();
    }

    @Test
    void rejectOrCancelReleasesEcrs() {
        long first = ecr();
        long second = ecr();
        long rejected = from(first);
        ok(include(engineer, rejected, second));
        long part = released(createPart(name()));
        add(rejected, "PART", part, "REVISE");
        editPart(part, "新規格");
        submit(rejected);
        ok(decide(rd1, task(rd1, rejected), "REJECT", "成本過高"));
        assertThat(state(rejected)).isEqualTo("REJECTED");
        assertThat(state(first)).isEqualTo("APPROVED");
        assertThat(state(second)).isEqualTo("APPROVED");
        assertThat(version("PART", part)).isEqualTo("A RELEASED");

        long cancelled = from(first);
        ok(cancel(engineer, cancelled));
        assertThat(state(first)).isEqualTo("APPROVED");
        from(first);
    }

    // ---- 受影響項目與發行 ----

    @Test
    void releasesAllKindsForProduction() {
        long child = released(createPart(name()));
        long extra = createPart(name());
        long finished = released(make(productId));
        finishedGood(productId, finished);
        long bom = bom(finished, lines(child));
        jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id = ?").params(JAN, bom).update();
        long drawing = document(true);
        ok(engineer.put("/api/documents/" + drawing + "/parts/" + child, null));
        production(productId);
        assertThat(tryAdd(engineer, form("IC", Map.of()), "PART", child, "REVISE").code()).isEqualTo("ec_required");

        long ecn = from(ecr(child));
        String options = "/api/changes/" + ecn + "/options?kind=";
        assertThat(engineer.get(options + "PART&id=" + child).body().path("problem").isNull()).isTrue();
        add(ecn, "PART", child, "REVISE");
        add(ecn, "PART", extra, "RELEASE");
        add(ecn, "BOM", bom, "REVISE");
        add(ecn, "DOCUMENT", drawing, "RELEASE");
        editPart(child, "散熱加強");
        editBom(engineer, bom, lines(child, extra));
        assertThat(change(ecn).path("kinds").valueStream().map(JsonNode::asString)).containsExactlyInAnyOrder("PART", "BOM", "DOCUMENT");

        release(ecn);
        assertThat(version("PART", child)).isEqualTo("B RELEASED");
        assertThat(version("PART", extra)).isEqualTo("A RELEASED");
        assertThat(version("BOM", bom)).isEqualTo("B RELEASED");
        assertThat(version("DOCUMENT", drawing)).isEqualTo("A RELEASED");
        assertThat(form(admin, ecn).path("form").path("effectiveDate").asString()).isEqualTo(today().toString());
    }

    @Test
    void listsEveryAffectedProduct() {
        long other = product(engineer);
        long shared = released(createPart(name()));
        for (long p : new long[] {productId, other}) {
            long finished = released(make(p));
            finishedGood(p, finished);
            releasedBom(finished, shared);
        }
        long ecn = from(ecr());
        add(ecn, "PART", shared, "REVISE");
        assertThat(ids(view(rd1, ecn).path("impact").path("products"), "id")).containsExactlyInAnyOrder(productId, other);

        for (long p : new long[] {productId, other}) {
            assertThat(search(Map.of("relatedProductId", p, "open", true))).contains(ecn);
        }
        assertThat(search(Map.of("productId", other))).doesNotContain(ecn);
        assertThat(search(Map.of("affectedProductId", other, "typeId", typeId("ECN")))).containsExactly(ecn);
        ok(cancel(engineer, ecn));
        assertThat(search(Map.of("relatedProductId", other, "open", true))).doesNotContain(ecn);
        assertThat(search(Map.of("relatedProductId", other))).contains(ecn);
    }

    @Test
    void projectCollectsFormsOfItsProducts() {
        long ecn = from(ecr());
        long project = jdbc.sql("INSERT INTO project (code, name, phase_id, start_date, end_date, created_by, updated_by)"
                + " SELECT ?, '散熱改善', phase_id, ?, ?, ?, ? FROM product WHERE id = ? RETURNING id")
                .params(unique("P-").toUpperCase(), today(), today().plusDays(30), userId(engineer), userId(engineer), productId)
                .query(Long.class).single();
        assertThat(search(Map.of("relatedProjectId", project))).isEmpty();
        jdbc.sql("INSERT INTO project_product (project_id, product_id) VALUES (?, ?)").params(project, productId).update();
        assertThat(search(Map.of("relatedProjectId", project))).contains(ecn);
    }

    @Test
    void searchesByEffectiveDate() {
        long ecn = releasedEcn(ecr());
        long draft = from(ecr());
        LocalDate today = today();
        Map<String, Object> filter = new HashMap<>(Map.of("typeId", typeId("ECN"), "productId", productId));
        assertThat(search(filter)).containsExactly(draft, ecn);
        filter.putAll(Map.of("effectiveFrom", today.withDayOfMonth(1), "effectiveTo", today.withDayOfMonth(1).plusMonths(1)));
        assertThat(search(filter)).containsExactly(ecn);
        filter.put("effectiveFrom", today.plusDays(1));
        assertThat(search(filter)).isEmpty();
    }

    // ---- 執行項目與結案 ----

    @Test
    void assigneeCompletesAfterRelease() {
        long ecn = from(ecr());
        add(ecn, "PART", createPart(name()), "RELEASE");
        long task = task(ecn, maker);
        assertThat(complete(maker, ecn, task).code()).isEqualTo("not_released");
        release(ecn);
        long added = task(ecn, qa);
        assertThat(complete(engineer, ecn, task).code()).isEqualTo("not_assignee");
        assertThat(maker.post("/api/ecns/" + ecn + "/tasks/" + task + "/complete", Map.of("result", " ")).status()).isEqualTo(400);

        ok(complete(maker, ecn, task));
        JsonNode done = view(maker, ecn).path("tasks").valueStream().filter(t -> t.path("task").path("id").asLong() == task)
                .findFirst().orElseThrow();
        assertThat(done.path("task").path("completedAt").isNull()).isFalse();
        assertThat(done.path("task").path("result").asString()).isEqualTo("已更新並公告");
        assertThat(done.path("canComplete").asBoolean()).isFalse();
        assertThat(complete(maker, ecn, task).code()).isEqualTo("task_completed");
        assertThat(engineer.send(HttpMethod.DELETE, "/api/ecns/" + ecn + "/tasks/" + task, null).code()).isEqualTo("task_completed");

        ok(engineer.put("/api/ecns/" + ecn + "/tasks/" + added, task(maker, "通知產線")));
        ok(complete(maker, ecn, added));
    }

    @Test
    void closeNeedsAllTasksDone() {
        long ecr = ecr();
        long ecn = from(ecr);
        assertThat(close(engineer, ecn).status()).isEqualTo(409);
        add(ecn, "PART", createPart(name()), "RELEASE");
        long task = task(ecn, maker);
        release(ecn);
        assertThat(state(ecr)).isEqualTo("IN_PROGRESS");

        Response r = close(engineer, ecn);
        assertThat(r.code()).isEqualTo("open_tasks");
        assertThat(r.body().path("errors").path(0).path("message").asString()).contains("更新作業指導書");
        assertThat(state(ecn)).isEqualTo("RELEASED");
        ok(complete(maker, ecn, task));
        assertThat(close(rd1, ecn).code()).isEqualTo("not_allowed");
        ok(close(engineer, ecn));
        assertThat(state(ecn)).isEqualTo("CLOSED");
        assertThat(state(ecr)).isEqualTo("CLOSED");
        assertThat(tryTask(engineer, ecn, maker).code()).isEqualTo("not_editable");
    }

    @Test
    void documentControlCanClose() {
        long ecn = releasedEcn(ecr());
        ApiClient documentControl = loginAs("DOC_CONTROL");
        assertThat(view(documentControl, ecn).path("canClose").asBoolean()).isTrue();
        assertThat(view(rd1, ecn).path("canClose").asBoolean()).isFalse();
        ok(close(documentControl, ecn));
        assertThat(state(ecn)).isEqualTo("CLOSED");
    }

    @Test
    void openTasksBlockDeactivationAndLeavingTeam() {
        long ecn = from(ecr());
        task(ecn, maker);
        String work = number(ecn, "formNumber") + " 更新作業指導書";
        long member = jdbc.sql("SELECT id FROM team_member WHERE product_id = ? AND user_id = ?").params(productId, userId(maker))
                .query(Long.class).single();
        Response left = lead.post("/api/teams/PRODUCT/" + productId + "/members/" + member + "/leave", null);
        assertThat(left.code()).isEqualTo("unfinished_work");
        assertThat(left.body().toString()).contains("執行項目", work);

        // 停用時列出這些項目，由管理員改派
        int version = jdbc.sql("SELECT version FROM app_user WHERE id = ?").param(userId(maker)).query(Integer.class).single();
        Response r = admin.post("/api/settings/users/" + userId(maker) + "/deactivate", Map.of("version", version));
        assertThat(r.body().toString()).contains("執行項目", work);
        assertThat(codes(tryTask(engineer, ecn, maker))).containsExactly("user_unavailable");
    }

    @Test
    void cancelledEcnLeavesNoWork() {
        long ecn = from(ecr());
        task(ecn, maker);
        ok(cancel(engineer, ecn));
        int version = jdbc.sql("SELECT version FROM app_user WHERE id = ?").param(userId(maker)).query(Integer.class).single();
        assertThat(admin.post("/api/settings/users/" + userId(maker) + "/deactivate", Map.of("version", version)).body().toString())
                .doesNotContain("執行項目");
    }

    // ---- 通知 ----

    @Autowired
    ReminderJob reminders;

    private List<String> received(ApiClient user, String type) {
        return jdbc.sql("SELECT message FROM notification WHERE recipient_id = ? AND type = ? ORDER BY id").params(userId(user), type)
                .query(String.class).list();
    }

    @Test
    void assigneesAreNotifiedWhenWorkCanStart() {
        long ecn = from(ecr());
        add(ecn, "PART", createPart(name()), "RELEASE");
        ok(engineer.post("/api/ecns/" + ecn + "/tasks", task(maker, "更新作業指導書")));
        ok(engineer.post("/api/ecns/" + ecn + "/tasks", task(maker, "調整治具")));
        ok(engineer.post("/api/ecns/" + ecn + "/tasks", task(engineer, "自己的項目")));
        assertThat(received(maker, "TASK_ASSIGNED")).as("發行前還不需要執行").isEmpty();
        release(ecn);
        assertThat(received(maker, "TASK_ASSIGNED")).singleElement().asString().contains("更新作業指導書", "調整治具");
        assertThat(received(engineer, "TASK_ASSIGNED")).as("申請人自行安排的項目").isEmpty();

        // 發行後新增與改派立即通知，只改內容時不通知
        long task = task(ecn, qa);
        assertThat(received(qa, "TASK_ASSIGNED")).hasSize(1);
        assertThat(engineer.put("/api/ecns/" + ecn + "/tasks/" + task, task(qa, "改內容")).status()).isEqualTo(200);
        assertThat(received(qa, "TASK_ASSIGNED")).hasSize(1);
        assertThat(engineer.put("/api/ecns/" + ecn + "/tasks/" + task, task(rd1, "改內容")).status()).isEqualTo(200);
        assertThat(received(rd1, "TASK_ASSIGNED")).singleElement().asString().contains("改內容");
    }

    @Test
    void overdueTasksAreRemindedOnlyAfterRelease() {
        long ecn = from(ecr());
        add(ecn, "PART", createPart(name()), "RELEASE");
        long task = task(ecn, maker);
        jdbc.sql("UPDATE ecn_task SET due_date = ? WHERE id = ?").params(today().minusDays(1), task).update();
        reminders.run();
        assertThat(received(maker, "WORK_OVERDUE")).as("尚未發行").isEmpty();
        release(ecn);
        reminders.run();
        reminders.run();
        assertThat(received(maker, "WORK_OVERDUE")).singleElement().asString().contains("更新作業指導書");
        ok(complete(maker, ecn, task));
        jdbc.sql("UPDATE notification SET dedup_key = NULL WHERE recipient_id = ?").param(userId(maker)).update();
        reminders.run();
        assertThat(received(maker, "WORK_OVERDUE")).as("完成後不再提醒").hasSize(1);
    }
}
