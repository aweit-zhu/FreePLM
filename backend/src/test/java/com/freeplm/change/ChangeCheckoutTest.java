package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 已發行項目的出庫：建立單據、下一版草稿與出庫必須一起完成。 */
class ChangeCheckoutTest extends ChangeFixture {

    private Response checkout(ApiClient by, String kind, long id) {
        return by.post("/api/changes/checkout/" + kind + "/" + id, Map.of("title", "修改規格", "productId", productId));
    }

    private JsonNode options(String kind, long id) {
        return engineer.get("/api/changes/checkout/" + kind + "/" + id).body();
    }

    private int forms() {
        return jdbc.sql("SELECT count(*) FROM form WHERE owner_id = ?").param(userId(engineer)).query(Integer.class).single();
    }

    @Test
    void createsFormRevisionAndCheckout() {
        long part = released(createPart(name()));
        assertThat(options("PART", part).path("mode").asString()).isEqualTo("CHANGE");
        long form = created(checkout(engineer, "PART", part)).path("formId").asLong();
        assertThat(version("PART", part)).isEqualTo("B DRAFT");
        assertThat(engineer.get("/api/parts/" + part).body().path("checkout").isNull()).isFalse();
        JsonNode item = change(form).path("items").path(0);
        assertThat(item.path("action").asString()).isEqualTo("REVISE");
        assertThat(item.path("heldBy").asString()).isNotEmpty();
        assertThat(form(engineer, form).path("form").path("title").asString()).isEqualTo("修改規格");

        JsonNode after = options("PART", part);
        assertThat(after.path("mode").asString()).isEqualTo("DRAFT");
        assertThat(after.path("formId").asLong()).isEqualTo(form);
    }

    @Test
    void worksForBomAndDocument() {
        long bom = releasedBom(released(make()), released(createPart(name())));
        long document = document(true);
        long dc = form("DC", Map.of());
        add(dc, "DOCUMENT", document, "RELEASE");
        releaseForm(dc);
        created(checkout(engineer, "BOM", bom));
        created(checkout(engineer, "DOCUMENT", document));
        assertThat(version("BOM", bom)).isEqualTo("B DRAFT");
        assertThat(version("DOCUMENT", document)).isEqualTo("B DRAFT");
    }

    @Test
    void productionItemMustUseEcr() {
        long part = released(make());
        finishedGood(productId, part);
        production(productId);
        JsonNode options = options("PART", part);
        assertThat(options.path("mode").asString()).isEqualTo("ECR");
        assertThat(options.path("products")).hasSize(1);
        assertThat(options.path("ecrTypeId").asLong()).as("提出 ECR 的入口").isEqualTo(typeId("ECR"));
        int before = forms();
        assertThat(checkout(engineer, "PART", part).code()).isEqualTo("ec_required");
        assertThat(forms()).isEqualTo(before);
        assertThat(version("PART", part)).isEqualTo("A RELEASED");
    }

    @Test
    void rejectsItemsInReviewOrHeld() {
        ApiClient colleague = loginAs("RD_ENGINEER");
        long part = released(createPart(name()));
        long form = form("IC", Map.of());
        add(form, "PART", part, "REVISE");
        ok(act(colleague, "PART", part, "checkout", null));
        assertThat(act(engineer, "PART", part, "checkout", null).status()).isEqualTo(409);
        assertThat(checkout(engineer, "PART", part).status()).isEqualTo(409);
        ok(act(colleague, "PART", part, "cancel", null));

        editPart(part, "新規格");
        submit(form);
        String number = form(admin, form).path("form").path("formNumber").asString();
        Response r = checkout(engineer, "PART", part);
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.body().path("detail").asString()).contains(number);
        assertThat(options("PART", part).path("formNumber").asString()).isEqualTo(number);
    }

    @Test
    void failureLeavesNothingBehind() {
        long part = released(createPart(name()));
        int before = forms();
        assertThat(engineer.post("/api/changes/checkout/PART/" + part, Map.of("title", "x")).status()).isEqualTo(422);
        assertThat(engineer.post("/api/changes/checkout/PART/" + part, Map.of("title", "x", "productId", 999999999L)).status())
                .isGreaterThanOrEqualTo(400);
        assertThat(engineer.post("/api/changes/checkout/PART/" + part,
                Map.of("title", "x", "productId", productId, "attributes", Map.of("unknown", "1"))).status()).isEqualTo(422);
        assertThat(checkout(loginAs("VIEWER"), "PART", part).status()).isEqualTo(403);
        obsolete(part, today().plusDays(3));
        assertThat(checkout(engineer, "PART", part).code()).isEqualTo("item_obsolete");
        assertThat(options("PART", part).path("mode").asString()).isEqualTo("DENIED");
        assertThat(forms()).isEqualTo(before);
        assertThat(version("PART", part)).isEqualTo("A RELEASED");
    }

    @Test
    void neverReleasedDraftIsCheckedOutDirectly() {
        long part = createPart(name());
        assertThat(options("PART", part).path("mode").asString()).isEqualTo("DRAFT");
        assertThat(checkout(engineer, "PART", part).status()).isEqualTo(409);
        ok(act(engineer, "PART", part, "checkout", null));
    }
}
