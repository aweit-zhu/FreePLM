package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 受影響項目的加入、占用、改版複製與移除。 */
class ChangeItemTest extends ChangeFixture {

    @Test
    void eachFormAcceptsOnlyItsKind() {
        long part = make();
        long bom = bom(part, lines(released(createPart(name()))));
        Map<String, Long> ids = Map.of("PART", part, "BOM", bom, "DOCUMENT", document(true));
        Map<String, String> forms = Map.of("PART", "IC", "BOM", "BA", "DOCUMENT", "DC");
        forms.forEach((own, type) -> {
            long form = form(type, Map.of());
            ids.forEach((kind, id) -> {
                Response r = tryAdd(engineer, form, kind, id, "RELEASE");
                if (kind.equals(own)) {
                    assertThat(r.status()).as("%s", r.body()).isEqualTo(201);
                } else {
                    assertThat(r.code()).isEqualTo("wrong_kind");
                    assertThat(r.body().path("detail").asString()).contains(forms.get(kind).equals("IC") ? "Item Change"
                            : forms.get(kind).equals("BA") ? "BOM Apply" : "Document Change");
                }
            });
            assertThat(change(form).path("items")).hasSize(1);
        });
    }

    @Test
    void actionDependsOnReleaseState() {
        long form = form("IC", Map.of());
        long draft = createPart(name());
        long released = released(createPart(name()));
        long gone = released(createPart(name()));
        obsolete(gone, today().plusDays(5));
        assertThat(tryAdd(engineer, form, "PART", draft, "REVISE").code()).isEqualTo("not_released");
        assertThat(tryAdd(engineer, form, "PART", draft, "OBSOLETE").code()).isEqualTo("not_released");
        assertThat(tryAdd(engineer, form, "PART", released, "RELEASE").code()).isEqualTo("already_released");
        assertThat(tryAdd(engineer, form, "PART", gone, "REVISE").code()).isEqualTo("item_obsolete");
        assertThat(tryAdd(engineer, form, "PART", 999999999L, "RELEASE").status()).isEqualTo(422);

        String uri = "/api/changes/" + form + "/options?kind=PART&id=";
        assertThat(engineer.get(uri + draft).body().path("actions").valueStream().map(JsonNode::asString)).containsExactly("RELEASE");
        assertThat(engineer.get(uri + released).body().path("actions").valueStream().map(JsonNode::asString))
                .containsExactly("REVISE", "OBSOLETE");
        assertThat(engineer.get(uri + gone).body().path("problem").asString()).contains("停用");
    }

    @Test
    void itemBelongsToOneOpenForm() {
        long part = createPart(name());
        long first = form("IC", Map.of());
        long second = form("IC", Map.of());
        add(first, "PART", part, "RELEASE");
        for (long form : List.of(first, second)) {
            Response r = tryAdd(engineer, form, "PART", part, "RELEASE");
            assertThat(r.code()).isEqualTo("item_occupied");
            assertThat(r.body().path("detail").asString()).contains(form(admin, first).path("form").path("formNumber").asString());
        }
        ok(cancel(engineer, first));
        assertThat(version("PART", part)).as("以發行加入的草稿保留").isEqualTo("A DRAFT");
        add(second, "PART", part, "RELEASE");
    }

    @Test
    void reviseCopiesPartWithoutBom() {
        long child = released(createPart(name()));
        long part = released(make());
        long bom = releasedBom(part, child);
        long form = form("IC", Map.of());
        add(form, "PART", part, "REVISE");
        assertThat(version("PART", part)).isEqualTo("B DRAFT");
        assertThat(latest("PART", part).path("name").asString()).isEqualTo(data("PART", part).path("revisions").path(1).path("name").asString());
        assertThat(version("BOM", bom)).as("不連帶 BOM").isEqualTo("A RELEASED");
    }

    @Test
    void reviseCopiesBomLinesAndDocumentFiles() {
        long a = released(createPart(name()));
        long b = released(createPart(name()));
        long part = released(make());
        List<Map<String, Object>> lines = lines(a);
        lines.get(0).put("substitutes", List.of(Map.of("partId", b, "quantity", 2)));
        long bom = bom(part, lines);
        long apply = form("BA", Map.of());
        add(apply, "BOM", bom, "RELEASE");
        releaseForm(apply);

        long form = form("BA", Map.of());
        add(form, "BOM", bom, "REVISE");
        assertThat(version("BOM", bom)).isEqualTo("B DRAFT");
        assertThat(jdbc.sql("SELECT count(*) FROM bom_component c JOIN bom_revision r ON r.id = c.bom_revision_id "
                + "WHERE r.bom_id = ? AND r.rev = 'B' AND c.part_id IN (?, ?)").params(bom, a, b).query(Integer.class).single()).isEqualTo(2);

        long document = document(true);
        long dc = form("DC", Map.of());
        add(dc, "DOCUMENT", document, "RELEASE");
        releaseForm(dc);
        long next = form("DC", Map.of());
        add(next, "DOCUMENT", document, "REVISE");
        assertThat(version("DOCUMENT", document)).isEqualTo("B DRAFT");
        assertThat(data("DOCUMENT", document).path("files")).hasSize(1);
    }

    @Test
    void bomApplyCreatesMissingBom() {
        long part = released(make());
        long form = form("BA", Map.of());
        assertThat(engineer.get("/api/changes/" + form + "/options?kind=BOM&partId=" + part).body().path("problem").isNull()).isTrue();
        JsonNode item = created(engineer.post("/api/changes/" + form + "/items", Map.of("kind", "BOM", "partId", part, "action", "RELEASE")))
                .path("items").path(0);
        assertThat(version("BOM", item.path("subjectId").asLong())).isEqualTo("A DRAFT");
        assertThat(item.path("action").asString()).isEqualTo("RELEASE");
    }

    @Test
    void removeDeletesRevisionUnlessHeldByOthers() {
        ApiClient colleague = loginAs("RD_ENGINEER");
        long part = released(createPart(name()));
        long form = form("IC", Map.of());
        long item = add(form, "PART", part, "REVISE");
        ok(act(colleague, "PART", part, "checkout", null));

        Response removed = remove(engineer, form, item);
        assertThat(removed.code()).isEqualTo("checked_out");
        String name = colleague.get("/api/auth/me").body().path("displayName").asString();
        assertThat(removed.body().path("detail").asString()).contains(name);
        Response cancelled = cancel(engineer, form);
        assertThat(cancelled.code()).isEqualTo("checked_out");
        assertThat(cancelled.body().path("detail").asString()).contains(name);
        assertThat(version("PART", part)).isEqualTo("B DRAFT");

        ok(act(colleague, "PART", part, "cancel", null));
        ok(act(engineer, "PART", part, "checkout", null));
        ok(remove(engineer, form, item));
        assertThat(version("PART", part)).isEqualTo("A RELEASED");
        assertThat(change(form).path("items")).isEmpty();
        JsonNode log = admin.get("/api/audit-logs/subjects/FORM/" + form).body().path("items").get(0);
        assertThat(log.toString()).contains("changeItems", number(part));
    }

    @Test
    void partInFormCannotBeDeleted() {
        long part = make();
        bom(part, lines(createPart(name())));
        long form = form("BA", Map.of());
        created(engineer.post("/api/changes/" + form + "/items", Map.of("kind", "BOM", "partId", part, "action", "RELEASE")));
        ok(cancel(engineer, form));
        Response r = deletePart(engineer, part);
        assertThat(r.code()).isEqualTo("in_use");
        assertThat(r.body().path("detail").asString()).contains(form(admin, form).path("form").path("formNumber").asString());
    }

    @Test
    void onlyApplicantEditsDraft() {
        long part = createPart(name());
        long form = form("IC", Map.of());
        assertThat(tryAdd(loginAs("RD_ENGINEER"), form, "PART", part, "RELEASE").code()).isEqualTo("not_owner");
        long item = add(form, "PART", part, "RELEASE");
        assertThat(stock(engineer, form, item, "SCRAP").code()).isEqualTo("stock_not_applicable");
        submit(form);
        assertThat(remove(engineer, form, item).code()).isEqualTo("not_editable");
        assertThat(tryAdd(engineer, form, "PART", createPart(name()), "RELEASE").code()).isEqualTo("not_editable");
        assertThat(act(engineer, "PART", part, "checkout", null).status()).as("送簽後不能修改").isEqualTo(409);
    }

    @Test
    void requiresEditPermissionForItem() {
        long other = product();
        long part = createPart(dedicatedBodyOf(other));
        jdbc.sql("DELETE FROM team_member WHERE product_id = ? AND user_id = ?").params(other, userId(engineer)).update();
        assertThat(tryAdd(engineer, form("IC", Map.of()), "PART", part, "RELEASE").code()).isEqualTo("not_editable");
    }

    private Map<String, Object> dedicatedBodyOf(long product) {
        ok(lead.post("/api/teams/PRODUCT/" + product + "/members", Map.of("userId", userId(engineer), "teamRoleId", role("RD_MEMBER"))));
        return dedicatedBody(name(), product);
    }

    @Test
    void builtinFieldsAreStoredWithForm() {
        long form = form("IC", Map.of("description", "降低成本"));
        JsonNode attributes = form(engineer, form).path("values");
        assertThat(attributes.toString()).contains("降低成本", today().toString());
        ok(update(engineer, form, Map.of("attributes", Map.of("description", "改用新料", "planned_effective_date", "2027-03-01"))));
        assertThat(form(engineer, form).path("values").toString()).contains("改用新料", "2027-03-01");
        assertThat(jdbc.sql("SELECT description || planned_effective_date FROM release_form WHERE form_id = ?").param(form)
                .query(String.class).single()).isEqualTo("改用新料2027-03-01");
        assertThat(jdbc.sql("SELECT attributes::text FROM form WHERE id = ?").param(form).query(String.class).single()).isEqualTo("{}");
        assertThat(update(engineer, form, Map.of("attributes", Map.of("planned_effective_date", "不是日期"))).status()).isEqualTo(422);
    }
}
