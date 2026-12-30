package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 發行、生效日，以及單據結束時的項目狀態。 */
class ReleaseTest extends ChangeFixture {

    @Test
    void releasesAllItemsTogether() {
        long first = createPart(name());
        long second = released(createPart(name()));
        long third = released(createPart(name()));
        long form = formIn("IC", 5);
        add(form, "PART", first, "RELEASE");
        add(form, "PART", second, "REVISE");
        add(form, "PART", third, "OBSOLETE");
        editPart(second, "新規格");
        submit(form);
        assertThat(version("PART", first)).isEqualTo("A IN_REVIEW");
        assertThat(change(form).path("effectiveDate").asString()).isEqualTo(today().plusDays(5).toString());
        approve(form, rd1, qa);

        String date = today().plusDays(5).toString();
        assertThat(state(form)).isEqualTo("RELEASED");
        assertThat(version("PART", first)).isEqualTo("A RELEASED");
        assertThat(version("PART", second)).isEqualTo("B RELEASED");
        JsonNode revision = latest("PART", second);
        assertThat(revision.path("effectiveFrom").asString()).isEqualTo(date);
        assertThat(revision.path("changeNote").asString()).isEqualTo("變更原因");
        assertThat(revision.path("releasedFormNumber").asString()).isEqualTo(form(admin, form).path("form").path("formNumber").asString());
        assertThat(detail(third).path("part").path("obsoleteFrom").asString()).isEqualTo(date);
        assertThat(detail(third).path("part").path("obsoleteFormId").asLong()).isEqualTo(form);
        JsonNode view = change(form);
        assertThat(view.path("released").asBoolean()).isTrue();
        assertThat(view.path("effectiveDate").asString()).isEqualTo(date);
        assertThat(view.path("items").path(1).path("diff").toString()).as("發行後仍可看差異").contains("新規格");
        assertThat(notifications(form)).contains(note(engineer, "FORM_APPROVED"));
        assertThat(engineer.post("/api/forms/" + form + "/withdraw", Map.of()).status()).as("發行後不能撤回").isGreaterThanOrEqualTo(400);
        assertThat(cancel(engineer, form).status()).isEqualTo(409);
    }

    @Test
    void effectiveDateIsNeverBeforeCompletion() {
        long part = createPart(name());
        long form = formIn("IC", -10);
        add(form, "PART", part, "RELEASE");
        releaseForm(form);
        assertThat(latest("PART", part).path("effectiveFrom").asString()).isEqualTo(today().toString());
        assertThat(change(form).path("effectiveDate").asString()).isEqualTo(today().toString());
    }

    @Test
    void oneFailureRollsBackEverything() {
        long good = createPart(name());
        long child = released(createPart(name()));
        long parent = released(make());
        long form = form("IC", Map.of());
        add(form, "PART", good, "RELEASE");
        add(form, "PART", child, "OBSOLETE");
        submit(form);
        approve(form, rd1);
        releasedByDatabase(bom(parent, lines(child)));

        Response r = decide(qa, task(qa, form), "APPROVE", null);
        assertThat(r.code()).isEqualTo("release_failed");
        assertThat(messages(r)).singleElement().asString().contains(number(parent));
        assertThat(state(form)).isEqualTo("IN_REVIEW");
        assertThat(steps(form)).as("核准不成立").containsExactly("PASSED", "ACTIVE");
        assertThat(version("PART", good)).isEqualTo("A IN_REVIEW");
        assertThat(detail(child).path("part").path("obsoleteFrom").isNull()).isTrue();
    }

    private void releasedByDatabase(long bom) {
        jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id = ?").params(JAN, bom).update();
    }

    /** 一張停用子零件，另一張發行使用它的 BOM，只有一張可以成功。 */
    @Test
    void concurrentReleasesStayConsistent() throws Exception {
        for (int i = 0; i < 4; i++) {
            long child = released(createPart(name()));
            long bom = bom(released(make()), lines(child));
            long stop = form("IC", Map.of());
            add(stop, "PART", child, "OBSOLETE");
            long apply = form("BA", Map.of());
            add(apply, "BOM", bom, "RELEASE");
            submit(stop);
            submit(apply);
            approve(stop, rd1);
            approve(apply, rd1);
            long stopTask = task(qa, stop);
            long applyTask = task(qa, apply);
            CyclicBarrier start = new CyclicBarrier(2);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Callable<Integer> a = () -> {
                    start.await();
                    return decide(qa, stopTask, "APPROVE", null).status();
                };
                Callable<Integer> b = () -> {
                    start.await();
                    return decide(qa, applyTask, "APPROVE", null).status();
                };
                List<Future<Integer>> results = List.of(pool.submit(a), pool.submit(b));
                assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(204, 422);
            } finally {
                pool.shutdown();
            }
            boolean stopped = !detail(child).path("part").path("obsoleteFrom").isNull();
            assertThat(version("BOM", bom).equals("A RELEASED")).isNotEqualTo(stopped);
        }
    }

    /** 上層零件與子零件在另一張單據發行後，BOM 才能發行。 */
    @Test
    void bomNeedsReleasedPartsAtEffectiveDate() {
        long child = createPart(name());
        long parent = make();
        long ic = formIn("IC", 3);
        add(ic, "PART", child, "RELEASE");
        add(ic, "PART", parent, "RELEASE");
        releaseForm(ic);
        long bom = bom(parent, lines(child));
        long early = formIn("BA", 2);
        add(early, "BOM", bom, "RELEASE");
        assertThat(codes(trySubmit(early))).containsExactly("part_not_released", "part_not_released");
        ok(update(engineer, early, Map.of("attributes",
                Map.of("description", "變更原因", "planned_effective_date", today().plusDays(3).toString()))));
        releaseForm(early);
        assertThat(version("BOM", bom)).isEqualTo("A RELEASED");
    }

    // ---- 退回、撤回、否決與取消 ----

    @Test
    void returnAndWithdrawRestoreDrafts() {
        long part = released(createPart(name()));
        long form = form("IC", Map.of());
        add(form, "PART", part, "REVISE");
        editPart(part, "修改");
        submit(form);
        assertThat(version("PART", part)).isEqualTo("B IN_REVIEW");
        ok(decide(rd1, task(rd1, form), "RETURN", "請補充"));
        assertThat(state(form)).isEqualTo("DRAFT");
        assertThat(version("PART", part)).isEqualTo("B DRAFT");
        submit(form);
        ok(engineer.post("/api/forms/" + form + "/withdraw", Map.of("reason", "再修改")));
        assertThat(version("PART", part)).isEqualTo("B DRAFT");
        editPart(part, "再次修改");
        releaseForm(form);
        assertThat(version("PART", part)).isEqualTo("B RELEASED");
    }

    @Test
    void rejectKeepsDiffAndFreesItems() {
        long revised = released(createPart(name()));
        long fresh = createPart(name());
        long form = form("IC", Map.of());
        add(form, "PART", revised, "REVISE");
        add(form, "PART", fresh, "RELEASE");
        editPart(revised, "被否決的規格");
        submit(form);
        ok(decide(rd1, task(rd1, form), "REJECT", "不需要"));
        assertThat(state(form)).isEqualTo("REJECTED");
        assertThat(version("PART", revised)).isEqualTo("A RELEASED");
        assertThat(version("PART", fresh)).isEqualTo("A DRAFT");
        JsonNode view = change(form);
        assertThat(view.path("items").path(0).path("diff").toString()).contains("被否決的規格");
        assertThat(view.path("effectiveDate").isNull()).isTrue();
        long next = form("IC", Map.of());
        add(next, "PART", revised, "REVISE");
        add(next, "PART", fresh, "RELEASE");
    }

    @Test
    void cancelKeepsBomAndDocumentDiff() {
        long a = released(createPart(name()));
        long b = released(createPart(name()));
        long bom = releasedBom(released(make()), a);
        long form = form("BA", Map.of());
        add(form, "BOM", bom, "REVISE");
        editBom(engineer, bom, lines(a, b));
        ok(cancel(engineer, form));
        assertThat(version("BOM", bom)).isEqualTo("A RELEASED");
        assertThat(change(form).path("items").path(0).path("diff").toString()).contains(number(b));
    }

    // ---- 程式關卡與條件 ----

    @Test
    void programTriggeredFailureStopsAndNotifies() {
        long type = typeId("DC");
        Map<String, Object> program = programStep();
        publishFlow(type, manual("研發", "ANY", role("RD_LEAD")), program);
        try {
            long part = released(make());
            long document = document(true);
            long form = form("DC", Map.of());
            add(form, "DOCUMENT", document, "RELEASE");
            programPasses(form);
            submit(form);
            finishedGood(productId, part);
            jdbc.sql("INSERT INTO part_document (part_id, document_id) VALUES (?, ?)").params(part, document).update();
            production(productId);
            approve(form, rd1);
            awaitStep(form, 1, "ERROR");
            assertThat(state(form)).isEqualTo("IN_REVIEW");
            assertThat(version("DOCUMENT", document)).isEqualTo("A IN_REVIEW");
            assertThat(step(form, 1).toString()).contains("必須走工程變更");
            assertThat(notifications(form)).contains(note(engineer, "PROGRAM_FAILED"), note(admin, "PROGRAM_FAILED"));
        } finally {
            publishFlow(type, manual("研發", "ANY", role("RD_LEAD")), manual("文管", "ANY", role("DOC_CONTROL_REP")));
        }
    }

    @Test
    void flowConditionUsesItems() {
        long type = typeId("IC");
        publishFlow(type, when(rdStep("ANY"), "ALL", Map.of("source", "FACT", "key", "BUY_PART")), qaStep());
        try {
            long buy = form("IC", Map.of());
            add(buy, "PART", createPart(name()), "RELEASE");
            submit(buy);
            assertThat(steps(buy)).containsExactly("ACTIVE", "WAITING");
            long own = form("IC", Map.of());
            add(own, "PART", make(), "RELEASE");
            submit(own);
            assertThat(steps(own)).containsExactly("SKIPPED", "ACTIVE");
        } finally {
            publishFlow(type, rdStep("ANY"), qaStep());
        }
    }
}
