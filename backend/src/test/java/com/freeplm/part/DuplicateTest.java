package com.freeplm.part;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.common.BusinessDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 4.4 一料多號檢查。 */
class DuplicateTest extends PartFixture {

    @Autowired
    VersionService versions;

    private Map<String, Object> body(String name, String specification) {
        Map<String, Object> body = partBody(name);
        body.put("specification", specification);
        return body;
    }

    private JsonNode check(Map<String, Object> body) {
        var r = engineer.post("/api/parts/check-duplicates", body);
        assertThat(r.status()).isEqualTo(200);
        return r.body();
    }

    private ApiClient.Response waive(ApiClient by, long partId, ApiClient grantee) {
        return by.post("/api/parts/" + partId + "/duplicates/waivers", Map.of("userId", userId(grantee), "reason", "客戶指定兩個料號"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"Ab-12 電阻|1K Ω|ＡＢ１２電阻|1kΩ", "Ab-12 電阻|1K Ω|ab–12　電 阻|1K-Ω", "Ab-12 電阻|''|AB12電阻|' - '"})
    void ignoresCaseWidthSpaceAndHyphen(String name, String specification, String otherName, String otherSpecification) {
        String key = name();
        long id = createPart(body(name + key, specification));
        var rejected = engineer.post("/api/parts", body(otherName + key.toUpperCase().replace("-", ""), otherSpecification));
        assertThat(rejected.code()).isEqualTo("duplicate_part");
        assertThat(rejected.body().path("detail").asString()).contains(number(id));
    }

    @Test
    void differentContentIsNotExact() {
        String name = name();
        long id = createPart(body(name, "10K"));
        createPart(body(name, "22K"));
        Map<String, Object> otherCategory = body(name, "10K");
        otherCategory.put("categoryId", category(null, unique("D")));
        createPart(otherCategory);

        obsolete(id, BusinessDate.today().plusDays(1));
        assertThat(engineer.post("/api/parts", body(name, "10K")).code()).as("尚未到停用日").isEqualTo("duplicate_part");
        obsolete(id, BusinessDate.today());
        createPart(body(name, "10K"));
    }

    @Test
    void editingIntoDuplicateIsRejected() {
        String name = name();
        createPart(name);
        long id = createPart(name());
        assertThat(update(engineer, id, partBody(name)).code()).isEqualTo("duplicate_part");
        assertThat(update(engineer, id, partBody(name())).status()).isEqualTo(200);
    }

    @Test
    void comparesEveryRevisionStillInUse() {
        String current = name();
        String draft = name();
        long id = createPart(current);
        release(id, BusinessDate.today().minusDays(2));
        addRevision(id, "B", 2, draft);
        assertThat(engineer.post("/api/parts", partBody(current)).code()).isEqualTo("duplicate_part");
        assertThat(engineer.post("/api/parts", partBody(draft)).code()).isEqualTo("duplicate_part");
        release(id, BusinessDate.today());
        createPart(partBody(current));
    }

    @Test
    void listsSimilarParts() {
        String key = name();
        long id = createPart(body("降壓電源模組" + key, "12V 轉 5V"));
        JsonNode similar = check(body("降壓電源模組二代" + key, "24V"));
        assertThat(similar.findValuesAsString("partNumber")).containsExactly(number(id));
        assertThat(similar.get(0).path("kind").asString()).isEqualTo("SIMILAR");
        assertThat(check(body("降壓電源模組" + key, "12V轉5V")).get(0).path("kind").asString()).isEqualTo("EXACT");
        assertThat(check(body(name(), ""))).isEmpty();
        createPart(body("降壓電源模組二代" + key, "24V"));
    }

    @Test
    void similarPartNeedsReasonBeforeSubmit() {
        String key = name();
        long first = createPart("電源模組" + key);
        long second = createPart("電源模組二代" + key);
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(second), true)).extracting(FieldError::code).containsExactly("similar_reason_required");
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(second), true).get(0).message()).contains(number(first));

        String uri = "/api/parts/" + second + "/duplicates/reason";
        assertThat(engineer.put(uri, Map.of("partIds", Set.of(first), "reason", " ")).status()).isEqualTo(400);
        assertThat(engineer.put(uri, Map.of("partIds", Set.of(second), "reason", "x")).code()).isEqualTo("not_similar");
        assertThat(lead.put(uri, Map.of("partIds", Set.of(first), "reason", "x")).status()).isEqualTo(403);
        JsonNode view = engineer.put(uri, Map.of("partIds", Set.of(first), "reason", "輸出電流不同")).body();
        assertThat(view.path("matches").get(0).path("waivers").get(0).path("reason").asString()).isEqualTo("輸出電流不同");
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(second), true)).isEmpty();
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(first), true)).as("同一組零件填寫一次即可").isEmpty();
        assertThat(engineer.put(uri, Map.of("partIds", Set.of(first), "reason", "修正理由")).status()).isEqualTo(200);
    }

    @Test
    void waiverLetsGranteeCreateOnce() {
        ApiClient control = loginAs("DOC_CONTROL");
        ApiClient colleague = loginAs("RD_ENGINEER");
        String name = name();
        long id = createPart(name);
        assertThat(waive(engineer, id, colleague).status()).isEqualTo(403);
        assertThat(waive(control, id, colleague).status()).isEqualTo(200);
        assertThat(waive(control, id, colleague).code()).isEqualTo("already_waived");
        assertThat(engineer.post("/api/parts", partBody(name)).code()).as("只放行指定的人").isEqualTo("duplicate_part");

        JsonNode twin = created(colleague.post("/api/parts", partBody(name))).path("part");
        assertThat(colleague.post("/api/parts", partBody(name)).code()).as("只能使用一次").isEqualTo("duplicate_part");
        long twinId = twin.path("id").asLong();
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(twinId), true)).isEmpty();
        assertThat(update(colleague, twinId, partBody(name)).status()).as("之後儲存不需再放行").isEqualTo(200);

        JsonNode waiver = admin.get("/api/parts/" + twinId + "/duplicates").body().path("matches").get(0).path("waivers").get(0);
        assertThat(waiver.path("reason").asString()).isEqualTo("客戶指定兩個料號");
        assertThat(waiver.path("createdByName").asString()).isEqualTo(control.get("/api/auth/me").body().path("displayName").asString());
        JsonNode log = admin.get("/api/audit-logs/subjects/PART/" + id).body().path("items").get(0);
        assertThat(log.path("action").asString()).isEqualTo("DUPLICATE_WAIVED");
        assertThat(log.path("reason").asString()).isEqualTo("客戶指定兩個料號");
    }

    @Test
    void ownPartCannotBeWaived() {
        ApiClient both = loginAs("RD_ENGINEER", "DOC_CONTROL");
        String name = name();
        long others = createPart(name);
        assertThat(waive(both, others, both).code()).as("不能放行給自己").isEqualTo("own_part");
        long own = created(both.post("/api/parts", partBody(name()))).path("part").path("id").asLong();
        assertThat(waive(both, own, engineer).code()).isEqualTo("own_part");

        // 放行者建立的零件，不能由被放行者改成與既有零件相同
        long created = created(both.post("/api/parts", partBody(name()))).path("part").path("id").asLong();
        ApiClient colleague = loginAs("RD_ENGINEER");
        assertThat(waive(both, others, colleague).status()).isEqualTo(200);
        assertThat(update(colleague, created, partBody(name)).code()).isEqualTo("duplicate_part");
    }
}
