package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;

/** 出庫、入庫與小版本，以零件驗證共用的規則。 */
class VersionTest extends PartFixture {

    private Response act(ApiClient by, long partId, String action, Object body) {
        return by.post("/api/versions/PART/" + revisionId(partId) + "/" + action, body);
    }

    private void checkout(ApiClient by, long partId) {
        assertThat(act(by, partId, "checkout", null).status()).isEqualTo(204);
    }

    private JsonNode iterations(long partId) {
        return admin.get("/api/versions/PART/iterations?subjectId=" + partId).body();
    }

    private JsonNode latest(ApiClient by, long partId) {
        return by.get("/api/parts/" + partId).body().path("revisions").path(0);
    }

    private JsonNode checkoutOf(ApiClient by, long partId) {
        return by.get("/api/parts/" + partId).body().path("checkout");
    }

    @Test
    void othersSeeOnlyCheckedInContent() {
        String before = name();
        long id = createPart(before);
        ApiClient other = loginAs("RD_ENGINEER");
        assertThat(save(engineer, id, partBody(name())).code()).as("未出庫不能編輯").isEqualTo("not_checked_out");
        checkout(engineer, id);

        String after = name();
        assertThat(save(engineer, id, partBody(after)).status()).isEqualTo(200);
        assertThat(checkoutOf(engineer, id).path("workingCopy").path("name").asString()).isEqualTo(after);
        assertThat(latest(other, id).path("name").asString()).isEqualTo(before);
        JsonNode seen = checkoutOf(other, id);
        assertThat(seen.path("mine").asBoolean()).isFalse();
        assertThat(seen.path("userId").asLong()).isEqualTo(userId(engineer));
        assertThat(seen.path("checkedOutAt").isNull()).isFalse();
        assertThat(seen.path("workingCopy").isNull()).isTrue();

        for (Response r : List.of(act(other, id, "checkout", null), save(other, id, partBody(name())),
                act(other, id, "checkin", Map.of()), act(other, id, "cancel", null), deletePart(other, id))) {
            assertThat(r.code()).isEqualTo("checked_out");
            assertThat(r.body().path("detail").asString()).contains(seen.path("userName").asString());
        }

        assertThat(act(engineer, id, "checkin", Map.of("note", "改名")).body().path("version").asString()).isEqualTo("A.2");
        assertThat(latest(other, id).path("name").asString()).isEqualTo(after);
        assertThat(checkoutOf(other, id).path("userId").isNull()).isTrue();
        JsonNode newest = iterations(id).get(0);
        assertThat(newest.path("iterationNo").asInt()).isEqualTo(2);
        assertThat(newest.path("note").asString()).isEqualTo("改名");
        assertThat(newest.path("createdByName").asString()).isEqualTo(seen.path("userName").asString());
        checkout(other, id);
    }

    @Test
    void checkinWithoutChangesKeepsIteration() {
        String name = name();
        long id = createPart(name);
        checkout(engineer, id);
        assertThat(save(engineer, id, partBody(name)).status()).isEqualTo(200);
        JsonNode result = act(engineer, id, "checkin", Map.of()).body();
        assertThat(result.path("changed").asBoolean()).isFalse();
        assertThat(result.path("version").asString()).isEqualTo("A.1");
        assertThat(iterations(id).size()).isEqualTo(1);
        assertThat(checkoutOf(engineer, id).path("denied").isNull()).as("可以再出庫").isTrue();
    }

    @Test
    void failedCheckinKeepsChanges() {
        String taken = name();
        createPart(taken);
        long id = createPart(name());
        checkout(engineer, id);
        assertThat(save(engineer, id, partBody(taken)).status()).as("編輯時不檢查一料多號").isEqualTo(200);
        assertThat(act(engineer, id, "checkin", Map.of()).code()).isEqualTo("duplicate_part");
        assertThat(checkoutOf(engineer, id).path("workingCopy").path("name").asString()).isEqualTo(taken);
        assertThat(iterations(id).size()).isEqualTo(1);
    }

    @Test
    void staleWorkingCopyIsRejected() {
        long id = createPart(name());
        checkout(engineer, id);
        var body = partBody(name());
        body.put("version", 1);
        assertThat(save(engineer, id, body).body().path("version").asInt()).isEqualTo(2);
        assertThat(save(engineer, id, body).code()).as("另一個分頁已儲存").isEqualTo("stale_version");
    }

    @Test
    void cancelDiscardsChanges() {
        String before = name();
        long id = createPart(before);
        checkout(engineer, id);
        save(engineer, id, partBody(name()));
        assertThat(act(engineer, id, "cancel", null).status()).isEqualTo(204);
        assertThat(latest(engineer, id).path("name").asString()).isEqualTo(before);
        assertThat(latest(engineer, id).path("iterationNo").asInt()).isEqualTo(1);
        assertThat(iterations(id).size()).isEqualTo(1);
    }

    @Test
    void onlyLeadForcesCancelWithReason() {
        long id = createPart(name());
        checkout(engineer, id);
        String holder = checkoutOf(engineer, id).path("userName").asString();
        assertThat(checkoutOf(lead, id).path("canForceCancel").asBoolean()).isTrue();
        assertThat(act(loginAs("RD_ENGINEER"), id, "force-cancel", Map.of("reason", "x")).status()).isEqualTo(403);
        assertThat(act(lead, id, "force-cancel", Map.of("reason", " ")).status()).isEqualTo(400);
        assertThat(act(lead, id, "force-cancel", Map.of("reason", "請假")).status()).isEqualTo(204);
        assertThat(save(engineer, id, partBody(name())).code()).isEqualTo("not_checked_out");

        JsonNode entry = admin.get("/api/audit-logs/subjects/PART/" + id).body().path("items").get(0);
        assertThat(entry.path("action").asString()).isEqualTo("CHECKOUT_FORCE_CANCELLED");
        assertThat(entry.path("reason").asString()).isEqualTo("請假");
        assertThat(entry.path("beforeData").path("checkedOutBy").asString()).isEqualTo(holder);
        checkout(loginAs("RD_ENGINEER"), id);
    }

    @Test
    void checkoutNeedsDraftPermissionAndTeam() {
        long id = createPart(name());
        assertThat(act(admin, id, "checkout", null).code()).isEqualTo("permission_required");
        long dedicated = createPart(dedicatedBody(name(), product(engineer)));
        ApiClient outsider = loginAs("RD_ENGINEER");
        assertThat(act(outsider, dedicated, "checkout", null).code()).isEqualTo("not_in_team");
        assertThat(checkoutOf(outsider, dedicated).path("denied").asString()).contains("團隊");

        jdbc.sql("UPDATE part_revision SET status = 'IN_REVIEW' WHERE part_id = ?").param(id).update();
        assertThat(act(engineer, id, "checkout", null).code()).isEqualTo("revision_in_review");
        release(id, LocalDate.of(2026, 1, 1));
        assertThat(act(engineer, id, "checkout", null).code()).isEqualTo("revision_released");
        assertThat(checkoutOf(engineer, id).path("denied").asString()).contains("Item Change");
    }

    @Test
    void concurrentCheckoutSucceedsOnce() throws Exception {
        long id = createPart(name());
        long revision = revisionId(id);
        List<ApiClient> people = List.of(engineer, loginAs("RD_ENGINEER"), loginAs("RD_ENGINEER"), loginAs("RD_ENGINEER"));
        var pool = Executors.newFixedThreadPool(people.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> results = people.stream().map(p -> pool.submit(() -> {
                start.await();
                return p.post("/api/versions/PART/" + revision + "/checkout", null).status();
            })).toList();
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> f : results) {
                codes.add(f.get());
            }
            assertThat(codes).containsExactlyInAnyOrder(204, 409, 409, 409);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void unfinishedCheckoutIsListedWhenLeaving() {
        ApiClient member = loginAs("RD_ENGINEER");
        long product = product(engineer, member);
        long id = createPart(dedicatedBody(name(), product));
        long common = createPart(name());
        checkout(member, id);
        checkout(member, common);
        long userId = userId(member);
        long membership = 0;
        for (JsonNode m : lead.get("/api/teams/PRODUCT/" + product + "/members").body().path("members")) {
            membership = m.path("userId").asLong() == userId ? m.path("id").asLong() : membership;
        }
        Response leave = lead.post("/api/teams/PRODUCT/" + product + "/members/" + membership + "/leave", null);
        assertThat(leave.code()).isEqualTo("unfinished_work");
        assertThat(leave.body().path("errors").toString()).contains(number(id)).doesNotContain(number(common));

        int version = admin.get("/api/settings/users/" + userId).body().path("version").asInt();
        JsonNode result = admin.post("/api/settings/users/" + userId + "/deactivate", Map.of("version", version)).body();
        assertThat(result.path("unfinishedWork").toString()).contains("出庫中", number(id), number(common));
    }

    // ---- 小版本 ----

    @Test
    void restoringCreatesNewIteration() {
        String first = name();
        long id = createPart(first);
        update(engineer, id, partBody(name()));
        String third = name();
        update(engineer, id, partBody(third));
        JsonNode before = iterations(id);
        assertThat(before.findValuesAsString("iterationNo")).containsExactly("3", "2", "1");
        long firstIteration = before.get(2).path("id").asLong();

        assertThat(act(engineer, id, "restore", Map.of("iterationId", firstIteration)).code()).isEqualTo("not_checked_out");
        checkout(engineer, id);
        assertThat(act(engineer, id, "restore", Map.of("iterationId", firstIteration)).status()).isEqualTo(204);
        assertThat(latest(engineer, id).path("name").asString()).as("入庫前不變").isEqualTo(third);
        assertThat(act(engineer, id, "checkin", Map.of()).body().path("version").asString()).isEqualTo("A.4");
        assertThat(latest(engineer, id).path("name").asString()).isEqualTo(first);
        JsonNode after = iterations(id);
        assertThat(after.size()).isEqualTo(4);
        for (int i = 0; i < 3; i++) {
            assertThat(after.get(i + 1)).isEqualTo(before.get(i));
        }
        JsonNode same = compare(after.get(3), after.get(0));
        assertThat(same.path("comparison").path("same").asBoolean()).isTrue();
    }

    private JsonNode compare(JsonNode left, JsonNode right) {
        return engineer.get("/api/versions/PART/compare?left=" + left.path("id").asLong() + "&right="
                + right.path("id").asLong()).body();
    }

    @Test
    void comparesAnyTwoIterations() {
        String first = name();
        long id = createPart(first);
        var body = partBody(first);
        body.put("specification", "M3");
        update(engineer, id, body);
        JsonNode result = compare(iterations(id).get(1), iterations(id).get(0));
        assertThat(result.path("left").asString()).isEqualTo("A.1");
        assertThat(result.path("right").asString()).isEqualTo("A.2");
        for (JsonNode f : result.path("comparison").path("fields")) {
            boolean spec = f.path("label").asString().equals("規格");
            assertThat(f.path("changed").asBoolean()).as("%s", f).isEqualTo(spec);
            if (spec) {
                assertThat(f.path("left").isNull()).isTrue();
                assertThat(f.path("right").asString()).isEqualTo("M3");
            }
        }

        long another = createPart(name());
        assertThat(engineer.get("/api/versions/PART/compare?left=" + iterations(id).get(0).path("id").asLong() + "&right="
                + iterations(another).get(0).path("id").asLong()).code()).isEqualTo("different_subject");
    }

    @Test
    void iterationsCannotBeChanged() {
        long id = createPart(name());
        long iteration = iterations(id).get(0).path("id").asLong();
        assertThatThrownBy(() -> jdbc.sql("UPDATE revision_iteration SET snapshot = '{}' WHERE id = ?").param(iteration)
                .update()).isInstanceOf(DataAccessException.class).hasMessageContaining("小版本不能修改");
        assertThat(jdbc.sql("UPDATE revision_iteration SET is_released = true WHERE id = ?").param(iteration).update())
                .as("發行時可以標示").isEqualTo(1);
        assertThat(iterations(id).get(0).path("released").asBoolean()).isTrue();
    }

    /** 改版期間研發主管變更歸屬，入庫時以主檔為準。 */
    @Test
    void scopeOfReleasedPartFollowsMaster() {
        String name = name();
        long id = createPart(name);
        release(id, LocalDate.of(2026, 1, 1));
        addRevision(id, "B", 2, name);
        checkout(engineer, id);
        String renamed = name();
        assertThat(save(engineer, id, partBody(renamed)).status()).isEqualTo(200);
        long product = product(engineer);
        int version = detail(id).path("part").path("version").asInt();
        assertThat(lead.put("/api/parts/" + id + "/scope",
                Map.of("scope", "DEDICATED", "productIds", List.of(product), "version", version)).status()).isEqualTo(200);
        assertThat(act(engineer, id, "checkin", Map.of()).body().path("version").asString()).isEqualTo("B.2");
        JsonNode after = detail(id);
        assertThat(after.path("part").path("scope").asString()).isEqualTo("DEDICATED");
        assertThat(after.path("revisions").path(0).path("name").asString()).isEqualTo(renamed);
    }

    @Test
    void listFiltersByCheckout() {
        String name = name();
        long id = createPart(name);
        checkout(engineer, id);
        JsonNode row = admin.get("/api/parts?checkedOut=true&keyword=" + name).body().path("items").get(0);
        assertThat(row.path("checkedOutBy").asLong()).isEqualTo(userId(engineer));
        assertThat(row.path("revisionId").asLong()).isEqualTo(revisionId(id));
        assertThat(admin.get("/api/parts?checkedOut=false&keyword=" + name).body().path("total").asInt()).isZero();
    }
}
