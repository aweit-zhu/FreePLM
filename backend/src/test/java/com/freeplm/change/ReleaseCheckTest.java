package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 送簽前的檢查，以及必須走 EC 的判斷。 */
class ReleaseCheckTest extends ChangeFixture {

    // ---- 送簽檢查 ----

    @Test
    void listsAllPartProblemsAtOnce() {
        assertThat(codes(trySubmit(form("IC", Map.of())))).containsExactly("items_required");

        long same = released(createPart(name()));
        long held = createPart(name());
        long late = createPart(name());
        release(late, today());
        long gone = released(createPart(name()));
        long form = form("IC", Map.of());
        ok(tryAdd(engineer, form, "PART", same, "REVISE"));
        add(form, "PART", held, "RELEASE");
        add(form, "PART", late, "OBSOLETE");
        ok(tryAdd(engineer, form, "PART", gone, "OBSOLETE"));
        ok(act(engineer, "PART", held, "checkout", null));

        Response r = trySubmit(form);
        assertThat(r.status()).isEqualTo(422);
        assertThat(codes(r)).containsExactly("stock_disposition_required", "no_changes", "checked_out", "effective_date_conflict",
                "stock_disposition_required");
        assertThat(messages(r).get(2)).contains(engineer.get("/api/auth/me").body().path("displayName").asString());
        assertThat(state(form)).isEqualTo("DRAFT");
        assertThat(version("PART", same)).isEqualTo("B DRAFT");
    }

    @Test
    void requiresCustomAttributesOnlyAtSubmit() {
        long part = createPart(name());
        long form = form("IC", Map.of());
        add(form, "PART", part, "RELEASE");
        long definition = created(admin.post("/api/settings/attributes", Map.of("target", "PART", "categoryId", categoryId,
                "label", "顏色", "dataType", "TEXT", "required", true, "searchable", false, "sortOrder", 1)))
                .path("id").asLong();
        assertThat(definition).isPositive();
        assertThat(messages(trySubmit(form))).singleElement().asString().contains("顏色");
        require(definition, false);
        submit(form);
        require(definition, true);
        approve(form, rd1, qa);
        assertThat(version("PART", part)).as("簽核中才新增的必填不影響發行").isEqualTo("A RELEASED");
    }

    private void require(long definition, boolean required) {
        jdbc.sql("UPDATE custom_attribute SET is_required = ? WHERE id = ?").params(required, definition).update();
    }

    /** 屬性會影響其他測試的零件，因此測試後停用。 */
    @AfterEach
    void deactivateAttributes() {
        jdbc.sql("UPDATE custom_attribute SET is_active = false").update();
    }

    @Test
    void checksBomComponents() {
        long empty = created(engineer.post("/api/parts/" + released(make()) + "/bom", null)).path("bom").path("id").asLong();
        long draft = createPart(name());
        long future = createPart(name());
        release(future, today().plusDays(10));
        long ending = released(createPart(name()));
        long parent = make();
        long bom = bom(parent, lines(draft, future, ending));
        obsolete(ending, today().plusDays(30));
        long form = form("BA", Map.of());
        add(form, "BOM", empty, "RELEASE");
        add(form, "BOM", bom, "RELEASE");

        Response r = trySubmit(form);
        assertThat(messages(r)).anyMatch(m -> m.contains("子零件"));
        assertThat(codes(r)).filteredOn("part_not_released"::equals).as("上層、草稿與尚未生效的子零件").hasSize(3);
        assertThat(messages(r)).anyMatch(m -> m.contains(number(ending)) && m.contains("停用"));
        for (long p : List.of(parent, draft, future)) {
            assertThat(messages(r)).anyMatch(m -> m.contains(number(p)) && m.contains("沒有生效的版次"));
        }
    }

    @Test
    void obsoletePartMustNotBeInUse() {
        long child = released(createPart(name()));
        long parent = released(make());
        releasedBom(parent, child);
        long form = form("IC", Map.of());
        add(form, "PART", child, "OBSOLETE");
        Response r = trySubmit(form);
        assertThat(codes(r)).containsExactly("part_in_use");
        assertThat(messages(r).get(0)).contains(number(parent));
        add(form, "PART", released(createPart(name())), "OBSOLETE");
        assertThat(codes(trySubmit(form))).containsExactly("part_in_use");
    }

    @Test
    void documentNeedsFile() {
        long form = form("DC", Map.of());
        add(form, "DOCUMENT", document(false), "RELEASE");
        assertThat(messages(trySubmit(form))).singleElement().asString().contains("檔案");
    }

    @Test
    void missingBuiltinFieldsAreListedWithItems() {
        long form = created(create(engineer, typeId("IC"), Map.of())).path("form").path("id").asLong();
        assertThat(errorFields(trySubmit(form))).contains("items").hasSize(3);
    }

    // ---- 必須走 EC ----

    @Test
    void finishedGoodInProductionRequiresEc() {
        long part = released(make());
        finishedGood(productId, part);
        long form = form("IC", Map.of());
        ok(tryAdd(engineer, form, "PART", part, "REVISE"));
        ok(cancel(engineer, form));
        production(productId);
        Response r = tryAdd(engineer, form("IC", Map.of()), "PART", part, "REVISE");
        assertThat(r.code()).isEqualTo("ec_required");
        assertThat(r.body().path("detail").asString()).contains("ECR", code(productId));
    }

    private String code(long product) {
        return jdbc.sql("SELECT code FROM product WHERE id = ?").param(product).query(String.class).single();
    }

    @Test
    void followsMultiLevelBomAndSubstitutes() {
        long top = released(make());
        long middle = released(make());
        long child = released(createPart(name()));
        long substitute = released(createPart(name()));
        long unrelated = released(createPart(name()));
        List<Map<String, Object>> lines = lines(child);
        lines.get(0).put("substitutes", List.of(Map.of("partId", substitute, "quantity", 1)));
        long lower = bom(middle, lines);
        long upper = bom(top, lines(middle));
        finishedGood(productId, top);
        production(productId);
        long form = form("IC", Map.of());
        assertThat(engineer.get("/api/changes/" + form + "/options?kind=PART&id=" + child).body().path("problem").isNull())
                .as("草稿 BOM 不計入").isTrue();
        jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id IN (?, ?)")
                .params(JAN, lower, upper).update();

        for (long id : List.of(top, middle, child, substitute)) {
            assertThat(tryAdd(engineer, form, "PART", id, "REVISE").code()).isEqualTo("ec_required");
        }
        ok(tryAdd(engineer, form, "PART", unrelated, "REVISE"));
        assertThat(tryAdd(engineer, form("BA", Map.of()), "BOM", lower, "REVISE").code()).as("BOM 看上層零件").isEqualTo("ec_required");
    }

    @Test
    void sharedPartListsEveryProduct() {
        long second = product(engineer);
        long shared = released(createPart(name()));
        for (long p : List.of(productId, second)) {
            long top = released(make());
            finishedGood(p, top);
            jdbc.sql("UPDATE bom_revision SET status = 'RELEASED', effective_from = ? WHERE bom_id = ?")
                    .params(JAN, bom(top, lines(shared))).update();
        }
        production(second);
        assertThat(ecDetail(shared)).contains(code(second)).doesNotContain(code(productId));
        production(productId);
        assertThat(ecDetail(shared)).contains(code(second), code(productId));
    }

    private String ecDetail(long part) {
        return tryAdd(engineer, form("IC", Map.of()), "PART", part, "REVISE").body().path("detail").asString();
    }

    @Test
    void documentFollowsRelatedParts() {
        long part = released(make());
        long document = document(true);
        finishedGood(productId, part);
        production(productId);
        long form = form("DC", Map.of());
        assertThat(engineer.get("/api/changes/" + form + "/options?kind=DOCUMENT&id=" + document).body().path("problem").isNull()).isTrue();
        jdbc.sql("INSERT INTO part_document (part_id, document_id) VALUES (?, ?)").params(part, document).update();
        assertThat(tryAdd(engineer, form, "DOCUMENT", document, "RELEASE").code()).isEqualTo("ec_required");
    }

    @Test
    void phaseChangeIsCheckedAtSubmitAndRelease() {
        long part = createPart(name());
        finishedGood(productId, part);
        long form = form("IC", Map.of());
        add(form, "PART", part, "RELEASE");
        production(productId);
        assertThat(codes(trySubmit(form))).containsExactly("ec_required");
        phase("DEVELOPMENT");
        submit(form);
        approve(form, rd1);
        production(productId);
        Response r = decide(qa, task(qa, form), "APPROVE", null);
        assertThat(r.code()).isEqualTo("release_failed");
        assertThat(codes(r)).containsExactly("ec_required");
        assertThat(version("PART", part)).isEqualTo("A IN_REVIEW");
        phase("DEVELOPMENT");
        approve(form, qa);
        assertThat(version("PART", part)).isEqualTo("A RELEASED");
    }

    private void phase(String code) {
        jdbc.sql("UPDATE product SET phase_id = (SELECT id FROM lifecycle_phase WHERE code = ? AND template_id = "
                + "(SELECT id FROM lifecycle_template WHERE subject = 'PRODUCT' LIMIT 1) LIMIT 1) WHERE id = ?").params(code, productId).update();
    }
}
