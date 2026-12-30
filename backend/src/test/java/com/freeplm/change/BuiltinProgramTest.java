package com.freeplm.change;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 流程可以選用的內建程式：重複料號檢查與 BOM 完整性檢查。 */
class BuiltinProgramTest extends ChangeFixture {

    @AfterEach
    void restoreFlows() {
        for (String type : List.of("IC", "BA")) {
            publishFlow(typeId(type), rdStep("ANY"), qaStep());
        }
    }

    private static Map<String, Object> program(String handler) {
        return new HashMap<>(Map.of("key", unique("p"), "name", handler, "kind", "PROGRAM", "handler", handler, "dueDays", 1));
    }

    private static Map<String, Object> output(Map<String, Object> program, String key) {
        return Map.of("source", "OUTPUT", "step", program.get("key"), "key", key, "operator", "GT", "value", "0");
    }

    private String message(long form, int index) {
        return step(form, index).path("calls").path(0).path("message").asString();
    }

    private String state(long form, String expected) {
        await(() -> formState(form).equals(expected));
        return formState(form);
    }

    private String formState(long form) {
        return jdbc.sql("SELECT state_code FROM form WHERE id = ?").param(form).query(String.class).single();
    }

    @Test
    void listsProgramsWithDescription() {
        List<JsonNode> programs = admin.get("/api/settings/approval-flows/options").body().path("builtins").valueStream().toList();
        assertThat(programs).extracting(p -> p.path("label").asString()).contains("重複料號檢查", "BOM 完整性檢查");
        assertThat(programs).filteredOn(p -> p.path("code").asString().equals("BOM_CHECK"))
                .allMatch(p -> p.path("description").asString().contains("BOM Apply"));
    }

    // ---- 重複料號檢查 ----

    @Test
    void uniquePartsPassAndSkipExtraStep() {
        Map<String, Object> check = program("DUPLICATE_CHECK");
        publishFlow(typeId("IC"), check, rdStep("ANY"), when(qaStep(), "ALL", output(check, "similarParts")));
        long form = form("IC", Map.of());
        add(form, "PART", make(), "RELEASE");
        submit(form);
        awaitStep(form, 0, "PASSED");
        assertThat(message(form, 0)).contains("已檢查 1 個零件", "沒有相同或相似");
        approve(form, rd1);
        assertThat(state(form, "RELEASED")).isEqualTo("RELEASED");
        assertThat(steps(form)).as("沒有相似零件時不需要品保").containsExactly("PASSED", "PASSED", "SKIPPED");
    }

    @Test
    void explainedSimilarPartsNeedExtraStep() {
        Map<String, Object> check = program("DUPLICATE_CHECK");
        publishFlow(typeId("IC"), check, rdStep("ANY"), when(qaStep(), "ALL", output(check, "similarParts")));
        String key = name();
        long first = createPart("電源模組" + key);
        long second = createPart("電源模組二代" + key);
        ok(engineer.put("/api/parts/" + second + "/duplicates/reason", Map.of("partIds", Set.of(first), "reason", "輸出電流不同")));
        long form = form("IC", Map.of());
        add(form, "PART", second, "RELEASE");
        submit(form);
        awaitStep(form, 0, "PASSED");
        assertThat(message(form, 0)).contains(number(second) + " 與 " + number(first) + " 相似", "皆已說明");
        approve(form, rd1, qa);
        assertThat(state(form, "RELEASED")).isEqualTo("RELEASED");
    }

    @Test
    void similarPartCreatedAfterSubmitReturnsForm() {
        publishFlow(typeId("IC"), rdStep("ANY"), program("DUPLICATE_CHECK"), qaStep());
        String key = name();
        long part = createPart("電源模組" + key);
        long form = form("IC", Map.of());
        add(form, "PART", part, "RELEASE");
        submit(form);
        long later = createPart("電源模組二代" + key);
        approve(form, rd1);
        assertThat(state(form, "DRAFT")).isEqualTo("DRAFT");
        assertThat(message(form, 1)).contains(number(later), "尚未填寫理由", "重新送簽");
    }

    // ---- BOM 完整性檢查 ----

    @Test
    void completeBomPasses() {
        long leaf = released(createPart(name()));
        long middle = released(make());
        releasedBom(middle, leaf);
        publishFlow(typeId("BA"), program("BOM_CHECK"), rdStep("ANY"));
        long top = released(make());
        long form = form("BA", Map.of());
        add(form, "BOM", bom(top, lines(middle)), "RELEASE");
        submit(form);
        awaitStep(form, 0, "PASSED");
        assertThat(message(form, 0)).contains("已檢查 1 份 BOM", "都有 BOM");
    }

    @Test
    void missingLowerBomIsReportedAndCounted() {
        long bare = released(make());
        long middle = released(make());
        releasedBom(middle, bare);
        Map<String, Object> check = program("BOM_CHECK");
        publishFlow(typeId("BA"), check, rdStep("ANY"), when(qaStep(), "ALL", output(check, "missingBoms")));
        long top = released(make());
        long form = form("BA", Map.of());
        add(form, "BOM", bom(top, lines(middle)), "RELEASE");
        submit(form);
        awaitStep(form, 0, "PASSED");
        assertThat(message(form, 0)).as("第二階的自製零件").contains(number(bare), "沒有生效的 BOM").doesNotContain(number(middle));
        approve(form, rd1, qa);
        assertThat(state(form, "RELEASED")).isEqualTo("RELEASED");
    }

    @Test
    void bomInSameFormCountsAsExisting() {
        publishFlow(typeId("BA"), program("BOM_CHECK"), rdStep("ANY"));
        long leaf = released(createPart(name()));
        long middle = released(make());
        long top = released(make());
        long form = form("BA", Map.of());
        add(form, "BOM", bom(middle, lines(leaf)), "RELEASE");
        add(form, "BOM", bom(top, lines(middle)), "RELEASE");
        submit(form);
        awaitStep(form, 0, "PASSED");
        assertThat(message(form, 0)).contains("已檢查 2 份 BOM", "都有 BOM");
    }

    @Test
    void partObsoletedAfterSubmitReturnsForm() {
        publishFlow(typeId("BA"), rdStep("ANY"), program("BOM_CHECK"));
        long child = released(createPart(name()));
        long form = form("BA", Map.of());
        add(form, "BOM", bom(released(make()), lines(child)), "RELEASE");
        submit(form);
        obsolete(child, today());
        approve(form, rd1);
        assertThat(state(form, "DRAFT")).isEqualTo("DRAFT");
        assertThat(message(form, 1)).contains(number(child), "停用");
    }

    @Test
    void otherFormsPassWithoutChecking() {
        long form = submitted(program("DUPLICATE_CHECK"), program("BOM_CHECK"), rdStep("ANY"));
        awaitStep(form, 1, "PASSED");
        assertThat(message(form, 0)).contains("不需要檢查");
        assertThat(message(form, 1)).contains("不需要檢查");
    }
}
