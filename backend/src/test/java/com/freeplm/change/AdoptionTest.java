package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 零件改版發行前的 BOM 採用確認。BOM 由 owner 申請，零件由 engineer 改版。 */
class AdoptionTest extends ChangeFixture {

    private ApiClient owner;
    private long child;

    @BeforeEach
    void setUpAdoption() {
        owner = loginAs("RD_ENGINEER");
        member(productId, owner, "RD_MEMBER");
        child = released(createPart(name()));
    }

    /** 由指定的人申請並發行，直接使用 children 的 BOM。products 為空時是共用 BOM。 */
    private long usedBy(ApiClient applicant, List<Long> products, long... children) {
        long bom = bom(released(make(products.toArray(Long[]::new))), lines(children));
        long form = form(applicant, "BA", Map.of());
        created(tryAdd(applicant, form, "BOM", bom, "RELEASE"));
        ok(applicant.post("/api/forms/" + form + "/submit", null));
        approve(form, rd1, qa);
        assertThat(version("BOM", bom)).isEqualTo("A RELEASED");
        return bom;
    }

    private long dedicated(ApiClient applicant) {
        return usedBy(applicant, List.of(productId), child);
    }

    /** 改版 child 並通過所有關卡。 */
    private long approvedRevision() {
        long form = form("IC", Map.of());
        add(form, "PART", child, "REVISE");
        editPart(child, name());
        submit(form);
        approve(form, rd1, qa);
        return form;
    }

    private String pending(ApiClient user) {
        return userId(user) + ":PENDING";
    }

    private String agreed(ApiClient user) {
        return userId(user) + ":AGREED";
    }

    @Test
    void noUsageReleasesDirectly() {
        long form = approvedRevision();
        assertThat(state(form)).isEqualTo("RELEASED");
        assertThat(confirms(form)).isEmpty();
    }

    @Test
    void applicantConfirmsAllBomsInOneTask() {
        dedicated(owner);
        dedicated(owner);
        dedicated(engineer);
        long form = approvedRevision();
        assertThat(state(form)).isEqualTo("IN_REVIEW");
        assertThat(steps(form)).containsOnly("PASSED");
        assertThat(confirms(form)).as("申請人自己的 BOM 視為同意").containsExactlyInAnyOrder(pending(owner), pending(owner), agreed(engineer));
        assertThat(notifications(form)).containsOnlyOnce(note(owner, "ADOPTION_PENDING")).doesNotContain(note(engineer, "ADOPTION_PENDING"));

        JsonNode inbox = owner.get("/api/adoptions").body();
        assertThat(inbox).hasSize(1);
        assertThat(inbox.path(0).path("boms").asInt()).isEqualTo(2);
        assertThat(adoption(owner, form).path("tasks").path(0).path("boms").asInt()).isEqualTo(2);
        assertThat(adopt(rd1, form, owner, true, null).code()).isEqualTo("not_assignee");
        ok(adopt(owner, form, owner, true, null));
        assertThat(state(form)).isEqualTo("RELEASED");
        assertThat(version("PART", child)).isEqualTo("B RELEASED");
        assertThat(owner.get("/api/adoptions").body()).isEmpty();
        assertThat(adopt(owner, form, owner, true, null).code()).isEqualTo("task_closed");
    }

    @Test
    void disagreeReturnsForm() {
        dedicated(owner);
        ApiClient other = loginAs("RD_ENGINEER");
        member(productId, other, "RD_MEMBER");
        dedicated(other);
        long form = approvedRevision();
        assertThat(adopt(owner, form, owner, false, " ").status()).as("必須填寫原因").isEqualTo(422);
        ok(adopt(owner, form, owner, false, "尺寸不合"));
        assertThat(state(form)).isEqualTo("DRAFT");
        assertThat(version("PART", child)).isEqualTo("B DRAFT");
        assertThat(confirms(form)).containsExactlyInAnyOrder(userId(owner) + ":DISAGREED", userId(other) + ":CANCELLED");
        assertThat(jdbc.sql("SELECT string_agg(message, '') FROM notification WHERE subject_id = ? AND subject_type = 'FORM' AND recipient_id = ?")
                .params(form, userId(engineer)).query(String.class).single()).contains("尺寸不合");
        // 重新送簽後重新確認
        submit(form);
        approve(form, rd1, qa);
        assertThat(confirms(form)).containsExactlyInAnyOrder(pending(owner), pending(other));
    }

    @Test
    void withdrawCancelsConfirmation() {
        dedicated(owner);
        long form = approvedRevision();
        ok(engineer.post("/api/forms/" + form + "/withdraw", Map.of("reason", "再想想")));
        assertThat(state(form)).isEqualTo("DRAFT");
        assertThat(confirms(form)).containsExactly(userId(owner) + ":CANCELLED");
        assertThat(owner.get("/api/adoptions").body()).isEmpty();
    }

    @Test
    void inactiveApplicantFallsBackToProductManager() {
        dedicated(owner);
        jdbc.sql("UPDATE app_user SET active = false WHERE id = ?").param(userId(owner)).update();
        assertThat(confirms(approvedRevision())).containsExactly(pending(lead));
    }

    @Test
    void applicantWhoLeftTeamFallsBackToProductManager() {
        dedicated(owner);
        jdbc.sql("UPDATE team_member SET left_on = ? WHERE product_id = ? AND user_id = ?").params(today(), productId, userId(owner)).update();
        assertThat(confirms(approvedRevision())).containsExactly(pending(lead));
    }

    @Test
    void sharedBomOfInactiveApplicantGoesToRdLead() {
        usedBy(owner, List.of(), child);
        jdbc.sql("UPDATE app_user SET active = false WHERE id = ?").param(userId(owner)).update();
        assertThat(confirms(approvedRevision())).containsExactly(pending(rd1));
    }

    @Test
    void newUsageDuringConfirmationIsAdded() {
        dedicated(owner);
        long form = approvedRevision();
        ApiClient other = loginAs("RD_ENGINEER");
        member(productId, other, "RD_MEMBER");
        dedicated(other);
        ok(adopt(owner, form, owner, true, null));
        assertThat(state(form)).isEqualTo("IN_REVIEW");
        assertThat(confirms(form)).containsExactlyInAnyOrder(agreed(owner), pending(other));
        ok(adopt(other, form, other, true, null));
        assertThat(state(form)).isEqualTo("RELEASED");
    }

    @Test
    void substituteUsageNeedsConfirmation() {
        long main = released(createPart(name()));
        long bom = bom(released(make(productId)), withSubstitute(main));
        long form = form(owner, "BA", Map.of());
        created(tryAdd(owner, form, "BOM", bom, "RELEASE"));
        ok(owner.post("/api/forms/" + form + "/submit", null));
        approve(form, rd1, qa);
        assertThat(confirms(approvedRevision())).containsExactly(pending(owner));
    }

    private List<Map<String, Object>> withSubstitute(long main) {
        List<Map<String, Object>> lines = lines(main);
        lines.get(0).put("substitutes", List.of(Map.of("partId", child, "quantity", 1)));
        return lines;
    }

    @Test
    void delegateAndReassign() {
        dedicated(owner);
        ApiClient delegate = loginAs("VIEWER");
        ApiClient other = loginAs("VIEWER");
        ok(owner.post("/api/approval-delegations", Map.of("delegateId", userId(delegate), "startDate", today().toString(),
                "endDate", today().toString())));
        long form = approvedRevision();
        assertThat(notifications(form)).contains(note(delegate, "ADOPTION_PENDING"));
        assertThat(adoption(delegate, form).path("tasks").path(0).path("delegator").asString()).isNotEmpty();

        String uri = "/api/forms/" + form + "/adoption/reassign";
        Map<String, Object> body = Map.of("assigneeId", userId(owner), "userId", userId(other), "reason", "出差");
        assertThat(owner.post(uri, body).status()).isEqualTo(403);
        assertThat(admin.post(uri, Map.of("assigneeId", userId(owner), "userId", userId(engineer), "reason", "x")).code())
                .isEqualTo("self_approval");
        ok(admin.post(uri, body));
        assertThat(confirms(form)).containsExactlyInAnyOrder(userId(owner) + ":REASSIGNED", pending(other));
        assertThat(adopt(delegate, form, owner, true, null).code()).isEqualTo("task_closed");
        ok(adopt(other, form, other, true, null));
        assertThat(state(form)).isEqualTo("RELEASED");
    }

    @Test
    void pendingConfirmationBlocksLeavingAndTransfer() {
        dedicated(owner);
        long form = approvedRevision();
        long member = jdbc.sql("SELECT id FROM team_member WHERE product_id = ? AND user_id = ?").params(productId, userId(owner))
                .query(Long.class).single();
        Response left = lead.post("/api/teams/PRODUCT/" + productId + "/members/" + member + "/leave", null);
        assertThat(left.body().toString()).contains("BOM 採用確認");
        assertThat(transfer(form, owner).code()).isEqualTo("has_confirmation");
        int version = jdbc.sql("SELECT version FROM app_user WHERE id = ?").param(userId(owner)).query(Integer.class).single();
        Response r = admin.post("/api/settings/users/" + userId(owner) + "/deactivate", Map.of("version", version));
        assertThat(r.body().toString()).contains("BOM 採用確認");
    }

    private Response transfer(long form, ApiClient to) {
        return admin.post("/api/forms/" + form + "/transfer", Map.of("userId", userId(to), "ownerId", userId(to), "reason", "離職",
                "version", form(admin, form).path("form").path("version").asInt()));
    }

    @Test
    void failedReleaseKeepsConfirmationPending() {
        dedicated(owner);
        long form = approvedRevision();
        long top = released(make());
        finishedGood(productId, top);
        jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id = ?")
                .params(JAN, bom(top, lines(child))).update();
        production(productId);
        Response r = adopt(owner, form, owner, true, null);
        assertThat(state(form)).isEqualTo("IN_REVIEW");
        assertThat(r.status()).as("新增使用處，仍在等待其他確認").isEqualTo(204);
        JsonNode waiting = adoption(admin, form).path("confirms").valueStream()
                .filter(c -> c.path("result").asString().equals("PENDING")).findFirst().orElseThrow();
        Map<Long, ApiClient> people = Map.of(userId(lead), lead, userId(rd1), rd1);
        ApiClient next = people.get(waiting.path("assigneeId").asLong());
        assertThat(adopt(next, form, next, true, null).code()).isEqualTo("release_failed");
        assertThat(confirms(form)).contains(pending(next));
    }
}
