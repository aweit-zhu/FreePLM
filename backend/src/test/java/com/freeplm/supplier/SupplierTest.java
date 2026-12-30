package com.freeplm.supplier;

import static org.assertj.core.api.Assertions.assertThat;

import com.freeplm.ApiClient;
import com.freeplm.ApiClient.Response;
import com.freeplm.common.BusinessDate;
import com.freeplm.part.PartFixture;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 廠商、製造商料號、品保核准與報價。 */
class SupplierTest extends PartFixture {

    private static final LocalDate TODAY = BusinessDate.today();

    @Autowired
    VersionService versions;

    private ApiClient buyer;
    private ApiClient quality;
    private long maker;
    private long supplier;

    @BeforeEach
    void setUpSupplier() {
        buyer = loginAs("PURCHASING");
        quality = loginAs("QA");
        maker = company(true, false);
        supplier = company(false, true);
    }

    private long company(boolean manufacturer, boolean isSupplier) {
        String code = unique("V-");
        return created(buyer.post("/api/companies", Map.of("code", code, "name", "廠商" + code, "manufacturer", manufacturer,
                "supplier", isSupplier))).path("id").asLong();
    }

    private Response updateCompany(ApiClient by, long id, Map<String, Object> changes) {
        JsonNode c = by.get("/api/companies/" + id).body();
        Map<String, Object> body = new HashMap<>(Map.of("name", c.path("name").asString(), "manufacturer", c.path("manufacturer").asBoolean(),
                "supplier", c.path("supplier").asBoolean(), "contact", "", "active", c.path("active").asBoolean(),
                "version", c.path("version").asInt()));
        body.putAll(changes);
        return by.put("/api/companies/" + id, body);
    }

    private static String mpn() {
        return "MPN-" + name().substring(0, 13);
    }

    private Response add(ApiClient by, long part, long manufacturer, String mpn) {
        return by.post("/api/parts/" + part + "/manufacturer-parts", Map.of("manufacturerId", manufacturer, "mpn", mpn));
    }

    private long added(long part, String mpn) {
        return created(add(buyer, part, maker, mpn)).path("items").valueStream().filter(i -> i.path("mpn").path("mpn").asString().equals(mpn))
                .findFirst().orElseThrow().path("mpn").path("id").asLong();
    }

    private JsonNode mpns(long part) {
        return engineer.get("/api/parts/" + part + "/manufacturer-parts").body();
    }

    private Response decide(ApiClient by, long id, String status, int version) {
        return by.put("/api/manufacturer-parts/" + id + "/status", Map.of("status", status, "reason", "驗證合格", "version", version));
    }

    // ---- 廠商 ----

    @Test
    void maintainsCompanies() {
        String code = unique("ti-");
        JsonNode c = created(buyer.post("/api/companies", Map.of("code", code, "name", "德州儀器", "manufacturer", true, "supplier", true)));
        assertThat(c.path("code").asString()).isEqualTo(code.toUpperCase());
        assertThat(buyer.post("/api/companies", Map.of("code", code.toUpperCase(), "name", "x", "manufacturer", true, "supplier", false)).code())
                .isEqualTo("duplicate_code");
        assertThat(buyer.post("/api/companies", Map.of("code", unique("X"), "name", "x", "manufacturer", false, "supplier", false)).code())
                .isEqualTo("kind_required");
        assertThat(engineer.post("/api/companies", Map.of("code", unique("X"), "name", "x", "manufacturer", true, "supplier", false)).status())
                .isEqualTo(403);
        assertThat(updateCompany(engineer, maker, Map.of()).status()).isEqualTo(403);
        assertThat(updateCompany(buyer, maker, Map.of("version", 99)).code()).isEqualTo("stale_version");
        JsonNode found = engineer.get("/api/companies?role=SUPPLIER&active=true&keyword=" + code).body();
        assertThat(found.path("total").asInt()).isEqualTo(1);
        assertThat(engineer.get("/api/companies?role=SUPPLIER&keyword=V-&size=100").body().path("items").valueStream()
                .noneMatch(i -> i.path("id").asLong() == maker)).isTrue();
    }

    @Test
    void disabledCompanyKeepsExistingUse() {
        long part = createPart(name());
        long id = added(part, mpn());
        assertThat(updateCompany(buyer, maker, Map.of("active", false)).status()).isEqualTo(200);
        assertThat(add(buyer, part, maker, mpn()).code()).isEqualTo("company_unavailable");
        assertThat(mpns(part).path("items").get(0).path("mpn").path("manufacturerActive").asBoolean()).isFalse();
        assertThat(buyer.put("/api/manufacturer-parts/" + id, Map.of("manufacturerId", maker, "mpn", mpn(), "priority", 2, "version", 1))
                .status()).as("既有資料仍可修改").isEqualTo(200);
    }

    @Test
    void companyInUseKeepsItsKind() {
        long part = createPart(name());
        long id = added(part, mpn());
        assertThat(updateCompany(buyer, maker, Map.of("manufacturer", false, "supplier", true)).code()).isEqualTo("in_use");
        assertThat(quote(buyer, id, Map.of()).status()).isEqualTo(201);
        assertThat(updateCompany(buyer, supplier, Map.of("manufacturer", true, "supplier", false)).code()).isEqualTo("in_use");
        JsonNode parts = engineer.get("/api/companies/" + supplier + "/parts").body();
        assertThat(parts.path("items").get(0).path("partId").asLong()).isEqualTo(part);
        assertThat(parts.path("items").get(0).path("supplied").asBoolean()).isTrue();
    }

    // ---- 製造商料號 ----

    @Test
    void onlyPurchasedParts() {
        Map<String, Object> body = partBody(name());
        body.put("source", "MAKE");
        Response r = add(buyer, createPart(body), maker, mpn());
        assertThat(r.code()).isEqualTo("part_not_purchased");
        assertThat(r.body().path("detail").asString()).contains("外購");
        long part = createPart(name());
        assertThat(add(engineer, part, maker, mpn()).status()).isEqualTo(403);
        assertThat(add(buyer, part, supplier, mpn()).code()).as("供應商不是製造商").isEqualTo("company_wrong_kind");
        assertThat(add(buyer, part, maker, " - ").status()).isEqualTo(400);
        JsonNode created = created(add(buyer, part, maker, mpn()));
        assertThat(created.path("items").get(0).path("mpn").path("status").asString()).isEqualTo("EVALUATING");
        obsolete(part, TODAY);
        assertThat(add(buyer, part, maker, mpn()).code()).isEqualTo("part_obsolete");
    }

    @Test
    void combinationIsUniqueWithinPart() {
        long part = createPart(name());
        String mpn = mpn();
        added(part, mpn);
        assertThat(add(buyer, part, maker, mpn.toLowerCase().replace("-", "")).code()).as("忽略大小寫與連字號").isEqualTo("duplicate_mpn");
        assertThat(add(buyer, part, company(true, false), mpn).status()).as("不同製造商可以同號").isEqualTo(201);
        assertThat(mpns(part).path("items").valueStream().map(i -> i.path("mpn").path("priority").asInt())).containsExactly(1, 2);
    }

    @Test
    void combinationOfAnotherPartIsBlockedUntilWaived() {
        String mpn = mpn();
        long first = createPart(name());
        added(first, mpn);
        long second = createPart(name());
        Response blocked = add(buyer, second, maker, mpn);
        assertThat(blocked.code()).isEqualTo("duplicate_part");
        assertThat(blocked.body().path("detail").asString()).contains(number(first), mpn);
        assertThat(mpns(second).path("items")).isEmpty();

        ApiClient documents = loginAs("DOC_CONTROL");
        assertThat(documents.post("/api/parts/" + first + "/duplicates/waivers",
                Map.of("userId", userId(buyer), "reason", "客戶指定兩個料號")).status()).isEqualTo(200);
        assertThat(add(buyer, second, maker, mpn).status()).isEqualTo(201);
        JsonNode match = engineer.get("/api/parts/" + second + "/duplicates").body().path("matches").get(0);
        assertThat(match.path("part").path("sharedMpn").asString()).contains(mpn);
        assertThat(match.path("waivers")).hasSize(1);
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(second), false)).isEmpty();
        assertThat(add(buyer, createPart(name()), maker, mpn).code()).as("放行只能使用一次").isEqualTo("duplicate_part");
    }

    @Test
    void obsoletePartDoesNotBlock() {
        String mpn = mpn();
        long old = createPart(name());
        added(old, mpn);
        obsolete(old, TODAY);
        assertThat(add(buyer, createPart(name()), maker, mpn).status()).isEqualTo(201);
    }

    @Test
    void sharedCombinationIsCheckedAtCheckinAndSubmit() {
        String mpn = mpn();
        long first = createPart(name());
        long second = createPart(name());
        added(first, mpn);
        obsolete(first, TODAY);
        added(second, mpn);
        obsolete(first, TODAY.plusDays(5));
        assertThat(update(engineer, second, partBody(name())).code()).isEqualTo("duplicate_part");
        assertThat(versions.findSubmitProblems(VersionKind.PART, revisionId(second), false))
                .anyMatch(p -> p.code().equals("duplicate_part") && p.message().contains(mpn));
    }

    // ---- 核准 ----

    @Test
    void onlyQualityDecides() {
        long part = createPart(name());
        String mpn = mpn();
        long id = added(part, mpn);
        assertThat(decide(buyer, id, "APPROVED", 1).status()).isEqualTo(403);
        assertThat(decide(admin, id, "APPROVED", 1).status()).as("管理員也不能核准").isEqualTo(403);
        assertThat(quality.put("/api/manufacturer-parts/" + id + "/status", Map.of("status", "APPROVED", "reason", " ", "version", 1)).status())
                .isEqualTo(400);
        JsonNode approved = decide(quality, id, "APPROVED", 1).body().path("items").get(0).path("mpn");
        assertThat(approved.path("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.path("statusReason").asString()).isEqualTo("驗證合格");
        assertThat(approved.path("statusByName").asString()).isNotEmpty();
        assertThat(decide(quality, id, "APPROVED", 2).code()).isEqualTo("invalid_status");
        assertThat(decide(quality, id, "DISABLED", 1).code()).isEqualTo("stale_version");

        // 核准後不能改成其他料號，避免略過品保
        assertThat(buyer.put("/api/manufacturer-parts/" + id, Map.of("manufacturerId", maker, "mpn", mpn(), "priority", 1, "version", 2))
                .code()).isEqualTo("mpn_decided");
        assertThat(delete(buyer, "/api/manufacturer-parts/" + id + "?version=2").code()).isEqualTo("mpn_decided");
        assertThat(buyer.put("/api/manufacturer-parts/" + id, Map.of("manufacturerId", maker, "mpn", mpn, "priority", 5, "version", 2))
                .status()).as("仍可調整優先順序").isEqualTo(200);

        JsonNode history = engineer.get("/api/audit-logs/subjects/PART/" + part).body();
        assertThat(history.toString()).contains("STATE_CHANGED", "驗證合格", mpn, "已核准");
    }

    @Test
    void deletesUndecidedMistakes() {
        long part = createPart(name());
        long id = added(part, mpn());
        assertThat(delete(engineer, "/api/manufacturer-parts/" + id + "?version=1").status()).isEqualTo(403);
        assertThat(delete(buyer, "/api/manufacturer-parts/" + id + "?version=1").status()).isEqualTo(200);
        assertThat(mpns(part).path("items")).isEmpty();
    }

    // ---- 報價 ----

    private Response quote(ApiClient by, long mpnId, Map<String, Object> changes) {
        Map<String, Object> body = new HashMap<>(Map.of("supplierId", supplier, "unitPrice", "12.500", "currency", "TWD", "minOrderQty", "1000",
                "leadTimeDays", 14, "validFrom", TODAY.minusDays(30).toString()));
        body.putAll(changes);
        return by.post("/api/manufacturer-parts/" + mpnId + "/quotes", body);
    }

    @Test
    void quotesAreKeptAfterExpiry() {
        long part = createPart(name());
        long id = added(part, mpn());
        created(quote(buyer, id, Map.of("validTo", TODAY.minusDays(1).toString())));
        created(quote(buyer, id, Map.of("validTo", TODAY.toString(), "unitPrice", "11")));
        JsonNode quotes = created(quote(buyer, id, Map.of("validFrom", TODAY.plusDays(1).toString(), "unitPrice", "10")))
                .path("items").get(0).path("quotes");
        assertThat(quotes.valueStream().map(q -> q.path("expired").asBoolean())).containsExactly(false, false, true);
        assertThat(quotes.valueStream().map(q -> q.path("upcoming").asBoolean())).containsExactly(true, false, false);
        assertThat(quotes.get(2).path("unitPrice").asString()).isEqualTo("12.5");

        long quoteId = quotes.get(2).path("id").asLong();
        Map<String, Object> change = Map.of("supplierId", supplier, "unitPrice", "9", "currency", "USD", "minOrderQty", "0.5", "leadTimeDays", 0,
                "validFrom", TODAY.toString(), "version", 1);
        assertThat(engineer.put("/api/supplier-quotes/" + quoteId, change).status()).isEqualTo(403);
        assertThat(buyer.put("/api/supplier-quotes/" + quoteId, change).status()).isEqualTo(200);
        assertThat(buyer.put("/api/supplier-quotes/" + quoteId, change).code()).isEqualTo("stale_version");
        assertThat(delete(buyer, "/api/supplier-quotes/" + quoteId + "?version=2").status()).isEqualTo(200);
    }

    @Test
    void rejectsInvalidQuotes() {
        long id = added(createPart(name()), mpn());
        assertThat(quote(engineer, id, Map.of()).status()).isEqualTo(403);
        assertThat(quote(buyer, id, Map.of("supplierId", maker)).code()).isEqualTo("company_wrong_kind");
        assertThat(quote(buyer, id, Map.of("validTo", TODAY.minusDays(60).toString())).code()).isEqualTo("invalid_period");
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("unitPrice", "-1"), Map.of("currency", "twd"), Map.of("minOrderQty", "0"),
                Map.of("leadTimeDays", -1))) {
            assertThat(quote(buyer, id, bad).status()).as("%s", bad).isEqualTo(400);
        }
        assertThat(decide(quality, id, "DISABLED", 1).status()).isEqualTo(200);
        assertThat(quote(buyer, id, Map.of()).code()).isEqualTo("mpn_disabled");
    }

    // ---- 搜尋 ----

    @Test
    void findsPartsAndCompaniesByMpn() {
        String mpn = mpn();
        long part = createPart(name());
        assertThat(engineer.get("/api/search?q=" + mpn).body().path("total").asInt()).isZero();
        long id = added(part, mpn);
        decide(quality, id, "APPROVED", 1);
        JsonNode found = engineer.get("/api/search?q=" + mpn.toLowerCase().replace("-", "")).body();
        assertThat(found.path("items").valueStream().map(h -> h.path("objectId").asLong())).containsExactly(part);
        assertThat(found.path("mpns").get(0).path("mpn").asString()).isEqualTo(mpn);
        assertThat(found.path("mpns").get(0).path("status").asString()).isEqualTo("APPROVED");

        // 零件改版或入庫後仍可搜尋，廠商改名後一起更新
        assertThat(update(engineer, part, partBody(name())).status()).isEqualTo(200);
        String renamed = "新名稱" + name();
        assertThat(updateCompany(buyer, maker, Map.of("name", renamed)).status()).isEqualTo(200);
        JsonNode both = engineer.get("/api/search?q=" + renamed).body();
        assertThat(both.path("items").valueStream().map(h -> h.path("type").asString())).containsExactlyInAnyOrder("SUPPLIER", "PART");
        updateCompany(buyer, maker, Map.of("active", false));
        assertThat(engineer.get("/api/search?type=SUPPLIER&q=" + renamed).body().path("items").get(0).path("state").asString())
                .isEqualTo("OBSOLETE");
        delete(buyer, "/api/manufacturer-parts/" + added2(part) + "?version=1");
        assertThat(engineer.get("/api/search?type=PART&q=TEMP" + part).body().path("total").asInt()).isZero();
    }

    private long added2(long part) {
        updateCompany(buyer, maker, Map.of("active", true));
        return added(part, "TEMP" + part);
    }

    @Test
    void advancedSearchByManufacturer() {
        long part = createPart(name());
        long id = added(part, mpn());
        decide(quality, id, "APPROVED", 1);
        Map<String, Object> query = Map.of("type", "PART", "match", "ALL", "includeOld", false, "descending", false, "columns", List.of("mpn", "mpnStatus"),
                "rules", List.of(Map.of("field", "manufacturer", "operator", "EQ", "value", String.valueOf(maker)),
                        Map.of("field", "mpnStatus", "operator", "EQ", "value", "APPROVED")));
        JsonNode found = engineer.post("/api/search/advanced", query).body();
        assertThat(found.path("total").asInt()).isEqualTo(1);
        assertThat(found.path("items").get(0).path("values").path("mpnStatus").asString()).isEqualTo("已核准");
    }
}
