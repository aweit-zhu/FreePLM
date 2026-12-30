package com.freeplm.ecr;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.change.ChangeFixture;
import com.freeplm.common.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/** ECR 的內容、受影響項目、影響範圍與狀態。申請人為 engineer，依研發主管、品保、製造的順序簽核。 */
class EcrTest extends ChangeFixture {

    private static final Map<String, String> CONTENT = Map.of("reason_type", "品質改善", "problem", "主機板過熱", "proposal", "改用散熱較佳的料件",
            "urgency", "緊急", "impact_cost", "每台增加 2 元", "impact_stock", "庫存 500 個用完為止", "impact_schedule", "延後 3 天",
            "impact_quality", "溫度降低 10 度");

    @Autowired
    private EcrLinks links;
    private ApiClient maker;

    @BeforeEach
    void setUpTeam() {
        maker = loginAs("VIEWER");
        member(productId, maker, "MANUFACTURING_REP");
    }

    // ---- 操作 ----

    private long ecr(Map<String, String> content) {
        return created(create(engineer, typeId("ECR"), content)).path("form").path("id").asLong();
    }

    private static Response tryItem(ApiClient by, long ecr, String kind, long id) {
        return by.post("/api/ecrs/" + ecr + "/items", Map.of("kind", kind, "id", id, "note", ""));
    }

    private JsonNode affect(long ecr, String kind, long id) {
        return created(tryItem(engineer, ecr, kind, id));
    }

    private JsonNode view(long ecr) {
        return admin.get("/api/ecrs/" + ecr).body();
    }

    private static List<String> texts(JsonNode list, String key) {
        return list.valueStream().map(i -> i.path(key).asString()).toList();
    }

    private String partNumber(long part) {
        return detail(part).path("part").path("partNumber").asString();
    }

    private String code(long product) {
        return jdbc.sql("SELECT code FROM product WHERE id = ?").param(product).query(String.class).single();
    }

    /** 內容完整並已核准的 ECR。 */
    private long approved() {
        long ecr = ecr(CONTENT);
        affect(ecr, "PART", createPart(name()));
        submit(ecr);
        approve(ecr, rd1, qa, maker);
        return ecr;
    }

    /** 只用於狀態銜接的 ECN，直接寫入資料。完整流程由 EcnTest 驗證。 */
    private long ecn() {
        long id = jdbc.sql("INSERT INTO form (form_number, type_version_id, title, state_code, owner_id, product_id, attributes, created_by, updated_by)"
                + " SELECT ?, v.id, '測試 ECN', 'DRAFT', ?, ?, '{}', ?, ? FROM form_type t JOIN form_type_version v ON v.form_type_id = t.id AND v.status = 'ACTIVE'"
                + " WHERE t.code = 'ECN' RETURNING id")
                .params(unique("ECN-"), userId(engineer), productId, userId(engineer), userId(engineer)).query(Long.class).single();
        jdbc.sql("INSERT INTO release_form (form_id) VALUES (?)").param(id).update();
        return id;
    }

    private String formNumber(long form) {
        return form(admin, form).path("form").path("formNumber").asString();
    }

    private void link(Runnable action) {
        transactions.executeWithoutResult(t -> action.run());
    }

    private List<Long> search(Map<String, Object> filter) {
        StringBuilder query = new StringBuilder("/api/forms?size=100&typeId=" + typeId("ECR"));
        filter.forEach((k, v) -> query.append('&').append(k).append('=').append(v));
        return admin.get(query.toString()).body().path("items").valueStream().map(r -> r.path("form").path("id").asLong()).toList();
    }

    // ---- 建立與送簽 ----

    @Test
    void everyoneButViewerCanCreate() {
        for (String role : List.of("QA", "PURCHASING")) {
            JsonNode form = created(create(loginAs(role), typeId("ECR"), Map.of())).path("form");
            assertThat(form.path("formNumber").asString()).matches("ECR-\\d{4}-\\d{4}");
            assertThat(form.path("stateLabel").asString()).isEqualTo("草稿");
        }
        assertThat(create(loginAs("VIEWER"), typeId("ECR"), Map.of()).status()).isEqualTo(403);
    }

    @Test
    void submitListsEverythingMissing() {
        long ecr = ecr(Map.of());
        Response r = trySubmit(ecr);
        assertThat(r.status()).isEqualTo(422);
        assertThat(errorFields(r)).containsExactlyInAnyOrderElementsOf(Stream.concat(Stream.of("items"),
                CONTENT.keySet().stream().map(k -> "attributes." + k)).toList());

        ok(update(engineer, ecr, Map.of("attributes", CONTENT)));
        assertThat(errorFields(trySubmit(ecr))).containsExactly("items");
        affect(ecr, "DOCUMENT", document(false));
        ok(trySubmit(ecr));
        assertThat(form(admin, ecr).path("values").path("impact_stock").path("text").asString()).isEqualTo("庫存 500 個用完為止");
    }

    // ---- 受影響項目與影響範圍 ----

    @Test
    void listsEveryUpperPartAndProduct() {
        long shared = released(createPart(name()));
        long[] modules = {released(make()), released(make()), released(make())};
        for (long m : modules) {
            releasedBom(m, shared);
        }
        long finished = released(make(productId));
        finishedGood(productId, finished);
        releasedBom(finished, modules);

        long ecr = ecr(Map.of());
        JsonNode view = affect(ecr, "PART", shared);
        assertThat(texts(view.path("impact").path("uppers"), "partNumber")).containsExactlyInAnyOrder(partNumber(modules[0]), partNumber(modules[1]),
                partNumber(modules[2]), partNumber(finished));
        JsonNode top = view.path("impact").path("uppers").valueStream().filter(u -> u.path("partId").asLong() == finished).findFirst().orElseThrow();
        assertThat(top.path("products").asString()).isEqualTo(code(productId));
        assertThat(top.path("via").asString().split("、")).hasSize(3);
        assertThat(top.path("draftOnly").asBoolean()).isFalse();
        assertThat(view.path("impact").path("products").valueStream().map(p -> p.path("id").asLong())).containsExactly(productId);

        long other = product(engineer);
        assertThat(search(Map.of("affectedProductId", productId))).contains(ecr);
        assertThat(search(Map.of("affectedProductId", other))).isEmpty();
    }

    @Test
    void bomAndDocumentAlsoTraceToProducts() {
        long finished = released(make(productId));
        finishedGood(productId, finished);
        long child = released(createPart(name()));
        long bom = bom(finished, lines(child));
        long drawing = document(false);
        ok(engineer.put("/api/documents/" + drawing + "/parts/" + child, null));

        long byBom = ecr(Map.of());
        JsonNode view = affect(byBom, "BOM", bom);
        assertThat(view.path("impact").path("uppers")).isEmpty();
        assertThat(texts(view.path("impact").path("products"), "code")).containsExactly(code(productId));

        long byDocument = ecr(Map.of());
        view = affect(byDocument, "DOCUMENT", drawing);
        assertThat(texts(view.path("impact").path("uppers"), "partNumber")).containsExactlyInAnyOrder(partNumber(child), partNumber(finished));
        assertThat(view.path("impact").path("uppers").valueStream().filter(u -> u.path("draftOnly").asBoolean())).as("只有草稿 BOM 使用").hasSize(1);
        assertThat(search(Map.of("affectedProductId", productId))).contains(byBom, byDocument);
    }

    @Test
    void itemsCanRepeatAcrossEcrsButNotWithinOne() {
        long part = createPart(name());
        long first = ecr(Map.of());
        long item = affect(first, "PART", part).path("items").path(0).path("id").asLong();
        assertThat(tryItem(engineer, first, "PART", part).code()).isEqualTo("item_exists");
        affect(ecr(Map.of()), "PART", part);
        assertThat(tryItem(engineer, first, "BOM", 999999999L).code()).isEqualTo("item_not_found");

        ok(engineer.put("/api/ecrs/" + first + "/items/" + item, Map.of("note", "改用新規格")));
        assertThat(view(first).path("items").path(0).path("note").asString()).isEqualTo("改用新規格");
        assertThat(admin.get("/api/audit-logs/subjects/FORM/" + first).body().toString()).contains("affectedItems", "改用新規格");
        ok(engineer.send(HttpMethod.DELETE, "/api/ecrs/" + first + "/items/" + item, null));
        assertThat(view(first).path("items")).isEmpty();
    }

    @Test
    void referencedPartCannotBeDeleted() {
        long part = createPart(name());
        long ecr = ecr(Map.of());
        affect(ecr, "PART", part);
        Response r = deletePart(engineer, part);
        assertThat(r.code()).isEqualTo("in_use");
        assertThat(r.body().path("detail").asString()).contains(formNumber(ecr));
    }

    // ---- 編輯與狀態 ----

    @Test
    void onlyOwnerEditsDraft() {
        long part = createPart(name());
        long ecr = ecr(CONTENT);
        assertThat(tryItem(lead, ecr, "PART", part).code()).isEqualTo("not_owner");
        affect(ecr, "PART", part);
        submit(ecr);
        for (Response r : List.of(tryItem(engineer, ecr, "PART", createPart(name())), update(engineer, ecr, Map.of("attributes", CONTENT)))) {
            assertThat(r.code()).isEqualTo("not_editable");
            assertThat(r.body().path("detail").asString()).contains("可以先撤回");
        }
        ok(engineer.post("/api/forms/" + ecr + "/withdraw", null));
        ok(update(engineer, ecr, Map.of("attributes", CONTENT)));
    }

    @Test
    void approvedAndRejected() {
        long ecr = approved();
        assertThat(state(ecr)).isEqualTo("APPROVED");
        assertThat(form(engineer, ecr).path("canEdit").asBoolean()).isFalse();

        long rejected = ecr(CONTENT);
        affect(rejected, "PART", createPart(name()));
        submit(rejected);
        ok(decide(rd1, task(rd1, rejected), "REJECT", "不需要變更"));
        assertThat(state(rejected)).isEqualTo("REJECTED");
        assertThat(cancel(engineer, rejected).status()).isEqualTo(409);
    }

    @Test
    void cancelNeedsReasonAndDraftOrApproved() {
        long draft = ecr(Map.of());
        assertThat(engineer.post("/api/forms/" + draft + "/cancel", Map.of("reason", " ")).status()).isEqualTo(400);
        ok(cancel(engineer, draft));
        long approved = approved();
        assertThat(cancel(lead, approved).code()).isEqualTo("not_owner");
        ok(cancel(engineer, approved));
        assertThat(state(approved)).isEqualTo("CANCELLED");
    }

    @Test
    void followsEcn() {
        long ecr = approved();
        long first = ecn();
        long second = ecn();
        link(() -> links.include(ecr, first, userId(engineer)));
        assertThat(state(ecr)).isEqualTo("IN_PROGRESS");
        assertThat(view(ecr).path("ecn").path("formNumber").asString()).isEqualTo(formNumber(first));
        assertThat(form(engineer, ecr).path("canCancel").asBoolean()).isFalse();
        Response r = cancel(engineer, ecr);
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.body().path("detail").asString()).contains(formNumber(first));
        Assertions.assertThatExceptionOfType(ApiException.class).isThrownBy(() -> link(() -> links.include(ecr, second, null)))
                .withMessageContaining(formNumber(first));

        link(() -> links.release(ecr, null));
        assertThat(state(ecr)).isEqualTo("APPROVED");
        assertThat(view(ecr).path("ecn").isNull()).isTrue();

        link(() -> links.include(ecr, second, null));
        link(() -> links.close(ecr, null));
        assertThat(state(ecr)).isEqualTo("CLOSED");
        assertThat(view(ecr).path("ecn").path("formNumber").asString()).isEqualTo(formNumber(second));
    }

    @Test
    void onlyApprovedEcrJoinsEcn() {
        long draft = ecr(Map.of());
        long ecn = ecn();
        Assertions.assertThatExceptionOfType(ApiException.class).isThrownBy(() -> link(() -> links.include(draft, ecn, null)))
                .withMessageContaining("只有已核准的 ECR");
        assertThat(view(draft).path("ecn").isNull()).isTrue();
    }

    // ---- 附件、搜尋與流程條件 ----

    @Test
    void approverPreviewsPhoto() {
        long ecr = ecr(CONTENT);
        affect(ecr, "PART", createPart(name()));
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 0};
        Response uploaded = engineer.upload("/api/forms/" + ecr + "/attachments", "defect.png", png);
        ok(uploaded);
        assertThat(engineer.upload("/api/forms/" + ecr + "/attachments", "tool.exe", "MZ".getBytes(StandardCharsets.US_ASCII)).status())
                .isEqualTo(422);
        submit(ecr);
        long file = uploaded.body().path(0).path("file").path("id").asLong();
        ok(rd1.get("/api/forms/" + ecr + "/attachments/" + file + "?preview=true"));
    }

    @Test
    void searchesByContentAndItem() {
        long part = createPart(name());
        long urgent = ecr(CONTENT);
        affect(urgent, "PART", part);
        Map<String, String> normal = new HashMap<>(CONTENT);
        normal.put("urgency", "一般");
        long other = ecr(normal);
        affect(other, "PART", createPart(name()));

        assertThat(search(Map.of("item", partNumber(part).toLowerCase()))).containsExactly(urgent);
        assertThat(search(Map.of("productId", productId, "urgency", "緊急"))).containsExactly(urgent);
        assertThat(search(Map.of("productId", productId, "ownerId", userId(engineer)))).containsExactly(other, urgent);
        assertThat(search(Map.of("productId", productId, "state", "APPROVED"))).isEmpty();
        assertThat(search(Map.of("keyword", formNumber(other)))).containsExactly(other);
    }

    @Test
    void itemSourceDecidesSteps() {
        long type = typeId("ECR");
        Map<String, Object> purchasing = when(manual("採購評估", "ANY", role("RD_LEAD")), "ALL", Map.of("source", "FACT", "key", "BUY_PART"));
        try {
            publishFlow(type, qaStep(), purchasing);
            long bought = ecr(CONTENT);
            affect(bought, "PART", createPart(name()));
            submit(bought);
            approve(bought, qa);
            assertThat(steps(bought)).containsExactly("PASSED", "ACTIVE");
            long made = ecr(CONTENT);
            affect(made, "PART", make());
            submit(made);
            approve(made, qa);
            assertThat(steps(made)).containsExactly("PASSED", "SKIPPED");
            assertThat(state(made)).isEqualTo("APPROVED");
        } finally {
            publishFlow(type, manual("主管審核", "ANY", role("RD_LEAD")), manual("品質確認", "ANY", role("QA_REP")),
                    manual("製造評估", "ANY", role("MANUFACTURING_REP")));
        }
    }
}
