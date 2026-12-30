package com.freeplm.demo;

import com.freeplm.access.DemoAccounts;
import com.freeplm.common.BusinessDate;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 全新資料庫以 demo profile 啟動時建立示範資料。以各示範帳號呼叫系統的 API 完成，因此簽核、版次與稽核紀錄都是實際操作的結果。
 *
 * <p>在 readiness 就緒前執行，{@code docker compose up --wait} 結束時已可使用。
 */
@Component
@Profile("demo")
@Order
class DemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoData.class);
    private static final int PROGRAM_WAIT_SECONDS = 60;

    /** BOM 的一列。 */
    private record Line(String part, int quantity) {
    }

    private final DemoAccounts accounts;
    private final DemoProgram program;
    private final Environment environment;
    private final JsonMapper json;

    private Map<String, Long> users;
    private DemoClient admin;
    private DemoClient rd;
    private DemoClient rd2;
    private DemoClient lead;
    private DemoClient qa;
    private DemoClient pur;
    private DemoClient mfg;
    private DemoClient doc;
    private DemoClient pm;

    private final Map<String, Long> types = new HashMap<>();
    private final Map<String, Long> teamRoles = new HashMap<>();
    private final Map<String, Long> categories = new HashMap<>();
    private final Map<String, Long> parts = new HashMap<>();
    private final Map<String, Long> boms = new HashMap<>();
    private long pcs;
    private long material;
    private long lamp;
    private long thermostat;
    private boolean programReady;

    DemoData(DemoAccounts accounts, DemoProgram program, Environment environment, JsonMapper json) {
        this.accounts = accounts;
        this.program = program;
        this.environment = environment;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        users = accounts.create();
        if (users.isEmpty()) {
            log.info("資料庫已有人員資料，不建立示範資料");
            return;
        }
        try {
            create();
            log.info("已建立示範資料");
        } catch (IOException | RuntimeException e) {
            // 系統仍可使用；不完整的資料無法接續建立
            log.error("示範資料沒有建立完成。請刪除示範環境的 volume 後重新啟動", e);
        }
    }

    private void create() throws IOException {
        admin = login("sysadmin");
        rd = login("rd");
        rd2 = login("rd2");
        lead = login("lead");
        qa = login("qa");
        pur = login("pur");
        mfg = login("mfg");
        doc = login("doc");
        pm = login("pm");
        settings();
        products();
        commonParts();
        lampParts();
        documents();
        suppliers();
        thermostatParts();
        phases();
        changeRequests();
        otherForms();
        lead.post("/search/saved", Map.of("name", "我出庫超過 3 天的零件", "shared", true, "query",
                Map.of("type", "PART", "match", "ALL", "includeOld", false, "columns", List.of(), "descending", false, "rules", List.of(
                        Map.of("field", "checkedOutBy", "operator", "EQ", "value", "ME"),
                        Map.of("field", "checkedOutAt", "operator", "OLDER", "value", "3")))));
    }

    private DemoClient login(String username) {
        return new DemoClient("http://127.0.0.1:" + environment.getRequiredProperty("local.server.port") + "/api", json, username,
                DemoAccounts.PASSWORD);
    }

    private static String day(int offset) {
        LocalDate date = BusinessDate.today().plusDays(offset);
        return date.toString();
    }

    // ---- 設定 ----

    private void settings() {
        rd.get("/form-types").forEach(t -> types.put(t.path("code").asString(), t.path("id").asLong()));
        pm.get("/teams/PRODUCT/roles").forEach(r -> teamRoles.put(r.path("code").asString(), r.path("id").asLong()));
        Map<String, String> names = new LinkedHashMap<>();
        names.put("FG", "成品");
        names.put("ASM", "組件");
        names.put("ELE", "電子零件");
        names.put("RES", "電阻");
        names.put("CAP", "電容");
        names.put("IC", "積體電路");
        names.put("SCR", "螺絲");
        names.put("CAS", "外殼");
        names.forEach((code, name) -> categories.put(code,
                admin.post("/settings/part-categories", Map.of("code", code, "name", name)).path("id").asLong()));
        pcs = admin.post("/settings/uoms", Map.of("code", "PCS", "name", "個", "decimalPlaces", 0)).path("id").asLong();
        admin.post("/settings/uoms", Map.of("code", "M", "name", "公尺", "decimalPlaces", 3));
        material = attribute("PART", "材質", "SELECT", List.of("ABS", "PC", "SUS304", "碳鋼鍍鋅"), "CAS", "SCR");
        attribute("PART", "封裝", "SELECT", List.of("0402", "0603", "0805", "QFN"), "RES", "CAP", "IC");
        attribute("DOCUMENT", "圖紙尺寸", "SELECT", List.of("A3", "A4"));

        programReady = admin.get("/settings/programs").path("available").asBoolean();
        if (!programReady) {
            log.warn("沒有設定 FREEPLM_SECRET_KEY，示範流程不使用外部程式");
            return;
        }
        long programId = admin.post("/settings/programs", Map.of("name", "成本試算（示範）", "url", program.url(), "secret", DemoProgram.SECRET,
                "timeoutSeconds", 10, "maxAttempts", 3, "active", true,
                "outputs", List.of(Map.of("key", "cost", "label", "變更成本", "type", "NUMBER")))).path("id").asLong();
        JsonNode flow = admin.get("/settings/approval-flows").valueStream().filter(f -> f.path("typeCode").asString().equals("ECN"))
                .findFirst().orElseThrow();
        List<Object> steps = new ArrayList<>();
        flow.path("published").path("steps").forEach(steps::add);
        steps.add(1, Map.of("key", "cost", "name", "成本試算", "kind", "PROGRAM", "endpointId", programId, "waitMode", "IMMEDIATE", "dueDays", 1));
        steps.add(2, Map.of("key", "budget", "name", "成本超標加簽", "kind", "MANUAL", "mode", "ANY", "dueDays", 2,
                "assignees", List.of(Map.of("teamRoleId", teamRoles.get("PRODUCT_MANAGER"))),
                "condition", Map.of("match", "ALL", "rules", List.of(Map.of("source", "ADD_APPROVAL", "step", "cost")))));
        String path = "/settings/approval-flows/" + flow.path("typeId").asLong();
        JsonNode draft = admin.put(path + "/draft", Map.of("steps", steps, "version", flow.path("draftVersion").asInt()));
        admin.post(path + "/publish", Map.of("version", draft.path("draftVersion").asInt()));
    }

    private long attribute(String target, String label, String type, List<String> options, String... categoryCodes) {
        return admin.post("/settings/attributes", Map.of("target", target, "label", label, "dataType", type, "options", options,
                "required", false, "categoryIds", List.of(categoryCodes).stream().map(categories::get).toList())).path("id").asLong();
    }

    // ---- 產品、專案與團隊 ----

    private void products() {
        lamp = product("DL-300", "護眼檯燈", "可調光的桌上型檯燈，已量產。");
        thermostat = product("TC-100", "智慧溫控器", "以 Wi-Fi 連線的室內溫控器，開發中。");
        long project = lead.post("/projects", Map.of("code", "P-2027-01", "name", "智慧溫控器開發", "startDate", day(-30), "endDate", day(240),
                "productIds", List.of(thermostat), "managerId", users.get("pm"))).path("project").path("id").asLong();
        team("PRODUCT", lamp);
        team("PRODUCT", thermostat);
        team("PROJECT", project);
    }

    private long product(String code, String name, String description) {
        return lead.post("/products", Map.of("code", code, "name", name, "description", description, "managerId", users.get("pm")))
                .path("product").path("id").asLong();
    }

    private void team(String kind, long id) {
        Map<String, String> members = Map.of("lead", "RD_LEAD", "rd", "RD_MEMBER", "rd2", "RD_MEMBER", "qa", "QA_REP",
                "pur", "PURCHASING_REP", "mfg", "MANUFACTURING_REP", "doc", "DOC_CONTROL_REP");
        members.forEach((user, role) -> pm.post("/teams/" + kind + "/" + id + "/members",
                Map.of("userId", users.get(user), "teamRoleId", teamRoles.get(role))));
    }

    // ---- 零件與 BOM ----

    /** product 為 null 時是共用零件。 */
    private void part(String key, String category, String source, Long product, String number, String name, String specification,
            Map<Long, String> attributes) {
        long id = rd.post("/parts", Map.of("partNumber", number, "categoryId", categories.get(category), "uomId", pcs,
                "scope", product == null ? "COMMON" : "DEDICATED", "productIds", product == null ? List.of() : List.of(product),
                "name", name, "specification", specification, "source", source, "attributes", attributes)).path("part").path("id").asLong();
        parts.put(key, id);
        List<Long> similar = rd.get("/parts/" + id + "/duplicates").path("matches").valueStream()
                .map(m -> m.path("part").path("id").asLong()).toList();
        if (!similar.isEmpty()) {
            rd.put("/parts/" + id + "/duplicates/reason", Map.of("partIds", similar, "reason", "規格不同，不能互相替代。"));
        }
    }

    private void part(String key, String category, String source, Long product, String name, String specification) {
        part(key, category, source, product, "", name, specification, Map.of());
    }

    private void commonParts() {
        part("SCREW", "SCR", "BUY", null, "", "十字盤頭螺絲", "M3 x 8mm", Map.of(material, "碳鋼鍍鋅"));
        part("RES", "RES", "BUY", null, "厚膜電阻", "10K 0603 1%");
        part("RES2", "RES", "BUY", null, "厚膜電阻", "22K 0603 1%");
        part("CAP", "CAP", "BUY", null, "陶瓷電容", "0.1uF 16V X7R 0603");
        part("ECAP", "CAP", "BUY", null, "電解電容", "100uF 25V");
        part("TRANS", "ELE", "BUY", null, "高頻變壓器", "EE13，輸出 5V 2A");
        part("POWER", "ASM", "MAKE", null, "電源模組", "AC 100-240V 轉 DC 5V 2A");
        release(rd, lamp, "IC", "發行共用零件", "檯燈與溫控器共用的零件。", "PART",
                "SCREW", "RES", "RES2", "CAP", "ECAP", "TRANS", "POWER");
        bom(rd, "POWER", new Line("TRANS", 1), new Line("ECAP", 2), new Line("CAP", 4), new Line("RES", 2));
        release(rd, lamp, "BA", "發行電源模組 BOM", "建立初版物料清單。", "BOM", "POWER");
    }

    private void lampParts() {
        part("LAMP", "FG", "MAKE", lamp, "DL-300W", "護眼檯燈 白色", "三段色溫，無藍光危害", Map.of());
        part("HEAD", "ASM", "MAKE", lamp, "燈頭組", "含燈板、導光板與鋁製散熱件");
        part("BOARD", "ASM", "MAKE", lamp, "LED 燈板", "9W，Ra95，48 顆燈珠");
        part("LED", "ELE", "BUY", lamp, "白光燈珠", "2835 封裝，0.2W，3000K");
        part("BASE", "CAS", "BUY", lamp, "", "檯燈底座", "白色，直徑 180 mm，內含 600 g 配重", Map.of(material, "ABS"));
        release(rd, lamp, "IC", "發行護眼檯燈零件", "試產前發行檯燈的專用零件。", "PART", "LAMP", "HEAD", "BOARD", "LED", "BASE");
        lead.post("/products/" + lamp + "/items", Map.of("partId", parts.get("LAMP")));
        bom(rd2, "BOARD", new Line("LED", 48), new Line("RES2", 6));
        bom(rd2, "HEAD", new Line("BOARD", 1), new Line("SCREW", 4));
        bom(rd, "LAMP", new Line("HEAD", 1), new Line("BASE", 1), new Line("POWER", 1), new Line("SCREW", 6));
        release(rd2, lamp, "BA", "發行燈頭組 BOM", "建立初版物料清單。", "BOM", "BOARD", "HEAD");
        release(rd, lamp, "BA", "發行護眼檯燈 BOM", "建立初版物料清單。", "BOM", "LAMP");
    }

    private void thermostatParts() {
        part("THERMO", "FG", "MAKE", thermostat, "TC-100W", "智慧溫控器 白色", "Wi-Fi 連線，5V 供電", Map.of());
        part("CONTROL", "ASM", "MAKE", thermostat, "溫控器控制板", "四層板，板厚 1.6 mm");
        part("MCU", "IC", "BUY", thermostat, "無線微控制器", "2.4GHz Wi-Fi，4MB Flash");
        part("SENSOR", "IC", "BUY", thermostat, "溫濕度感測器", "I2C，±0.3°C");
        part("COVER", "CAS", "BUY", thermostat, "", "溫控器上蓋", "86 x 86 mm 白色", Map.of(material, "ABS"));
        release(rd, thermostat, "IC", "發行溫控器零件", "工程樣品使用的專用零件。", "PART", "THERMO", "CONTROL", "MCU", "SENSOR", "COVER");
        lead.post("/products/" + thermostat + "/items", Map.of("partId", parts.get("THERMO")));
        bom(rd, "CONTROL", new Line("MCU", 1), new Line("SENSOR", 1), new Line("CAP", 8), new Line("POWER", 1));
        release(rd, thermostat, "BA", "發行控制板 BOM", "工程樣品的物料清單。", "BOM", "CONTROL");
        // 等待簽核的 BOM：研發主管已核准，輪到品保
        bom(rd2, "THERMO", new Line("CONTROL", 1), new Line("COVER", 1), new Line("SCREW", 4));
        long form = form(rd2, thermostat, "BA", "發行智慧溫控器 BOM", change("試產前發行成品的物料清單。", 0));
        item(rd2, form, "BOM", "THERMO", "RELEASE", null);
        submit(rd2, form);
        approve(lead, form, "用量與圖面一致。");
        qa.post("/forms/" + form + "/comments", Map.of("body", "請確認螺絲是否需要增加防鬆墊片。"));
    }

    private void bom(DemoClient by, String part, Line... lines) {
        long id = by.post("/parts/" + parts.get(part) + "/bom").path("bom").path("id").asLong();
        boms.put(part, id);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Line l : lines) {
            rows.add(Map.of("lineNo", (rows.size() + 1) * 10, "partId", parts.get(l.part()), "quantity", String.valueOf(l.quantity())));
        }
        edit(by, "BOM", id, "建立初版", content -> content.set("lines", json.valueToTree(rows)));
    }

    private static long revision(DemoClient by, String path, long id) {
        return by.get("/" + path + "/" + id).path("revisions").get(0).path("id").asLong();
    }

    /** 出庫、修改內容並入庫。 */
    private void edit(DemoClient by, String kind, long id, String note, Consumer<ObjectNode> change) {
        String path = kind.equals("PART") ? "parts" : "boms";
        long revision = revision(by, path, id);
        by.post("/versions/" + kind + "/" + revision + "/checkout");
        JsonNode detail = by.get("/" + path + "/" + id);
        JsonNode copy = detail.path("checkout").path("workingCopy");
        ObjectNode content = (ObjectNode) (copy.isObject() ? copy : detail.path("content")).deepCopy();
        change.accept(content);
        content.set("version", detail.path("checkout").path("version"));
        by.put("/" + path + "/" + id + "/working-copy", content);
        by.post("/versions/" + kind + "/" + revision + "/checkin", Map.of("note", note));
    }

    // ---- 單據 ----

    private static Map<String, String> change(String description, int effectiveInDays) {
        return Map.of("description", description, "planned_effective_date", day(effectiveInDays));
    }

    private long form(DemoClient by, long product, String type, String title, Map<String, String> attributes) {
        return by.post("/forms", Map.of("typeId", types.get(type), "title", title, "productId", product, "attributes", attributes))
                .path("form").path("id").asLong();
    }

    private void item(DemoClient by, long form, String kind, String key, String action, String stock) {
        long id = (kind.equals("PART") ? parts : boms).get(key);
        JsonNode items = by.post("/changes/" + form + "/items", Map.of("kind", kind, "id", id, "action", action)).path("items");
        if (stock != null) {
            long item = items.valueStream().filter(i -> i.path("subjectId").asLong() == id && i.path("kind").asString().equals(kind))
                    .findFirst().orElseThrow().path("id").asLong();
            by.put("/changes/" + form + "/items/" + item, Map.of("stockDisposition", stock));
        }
    }

    private static void submit(DemoClient by, long form) {
        by.post("/forms/" + form + "/submit");
    }

    private static void approve(DemoClient by, long form, String comment) {
        decide(by, form, "APPROVE", comment);
    }

    private static void decide(DemoClient by, long form, String decision, String comment) {
        long task = by.get("/forms/" + form + "/approval").path("tasks").get(0).path("id").asLong();
        by.post("/approval-tasks/" + task + "/decide", Map.of("decision", decision, "comment", comment));
    }

    /** 以一張單據發行多個同類項目。 */
    private long release(DemoClient by, long product, String type, String title, String description, String kind, String... keys) {
        long form = form(by, product, type, title, change(description, 0));
        for (String key : keys) {
            item(by, form, kind, key, "RELEASE", null);
        }
        submit(by, form);
        approve(lead, form, "內容確認無誤。");
        approve(qa, form, "檢驗結果合格。");
        return form;
    }

    // ---- 文件 ----

    private void documents() throws IOException {
        long power = document(rd, "DRAWING", "電源模組電路圖", "power-module.pdf", "POWER");
        long head = document(rd2, "DRAWING", "燈頭組裝圖", "lamp-head.pdf", "HEAD");
        long form = form(rd, lamp, "DC", "發行檯燈圖面", change("量產使用的正式圖面。", 0));
        for (long id : new long[] {power, head}) {
            rd.post("/changes/" + form + "/items", Map.of("kind", "DOCUMENT", "id", id, "action", "RELEASE"));
        }
        submit(rd, form);
        approve(lead, form, "與 BOM 一致。");
        approve(doc, form, "圖框與版次確認無誤。");
    }

    private long document(DemoClient by, String type, String name, String resource, String part) throws IOException {
        long id = by.post("/documents", Map.of("type", type, "name", name)).path("document").path("id").asLong();
        long revision = revision(by, "documents", id);
        by.post("/versions/DOCUMENT/" + revision + "/checkout");
        int version = by.get("/documents/" + id).path("checkout").path("version").asInt();
        by.upload("/documents/" + id + "/files?version=" + version, name + ".pdf",
                new ClassPathResource("demo/" + resource).getContentAsByteArray());
        by.post("/versions/DOCUMENT/" + revision + "/checkin", Map.of("note", "上傳初版"));
        by.put("/documents/" + id + "/parts/" + parts.get(part));
        return id;
    }

    // ---- 供應商 ----

    private void suppliers() {
        long resistor = company("HUAXIN", "華鑫電阻", true, false);
        long resistor2 = company("DEER", "大鹿電子", true, false);
        long magnetics = company("LEAD-MAG", "立德磁材", true, true);
        long trading = company("HONGDA", "宏達電子材料行", false, true);
        approveMpn(quote(mpn("RES", resistor, "HX0603F1002T5E", 1), trading, "0.0250", 5000, 14));
        approveMpn(quote(mpn("RES", resistor2, "DR-0603-10K-1", 2), trading, "0.0280", 5000, 7));
        approveMpn(quote(mpn("TRANS", magnetics, "LM-EE13-05200", 1), magnetics, "8.5", 1000, 30));
        mpn("RES2", resistor, "HX0603F2202T5E", 1);
    }

    private long company(String code, String name, boolean manufacturer, boolean supplier) {
        JsonNode created = pur.post("/companies", Map.of("code", code, "name", name, "manufacturer", manufacturer, "supplier", supplier,
                "contact", "示範資料，非實際廠商"));
        return created.path("id").isNumber() ? created.path("id").asLong() : created.path("company").path("id").asLong();
    }

    private long mpn(String part, long manufacturer, String mpn, int priority) {
        return pur.post("/parts/" + parts.get(part) + "/manufacturer-parts",
                Map.of("manufacturerId", manufacturer, "mpn", mpn, "priority", priority)).path("items").valueStream()
                .map(i -> i.path("mpn")).filter(m -> m.path("mpn").asString().equals(mpn)).findFirst().orElseThrow().path("id").asLong();
    }

    private long quote(long mpn, long supplier, String price, int minimum, int leadTime) {
        pur.post("/manufacturer-parts/" + mpn + "/quotes", Map.of("supplierId", supplier, "unitPrice", price, "currency", "TWD",
                "minOrderQty", minimum, "leadTimeDays", leadTime, "validFrom", day(-30), "validTo", day(150)));
        return mpn;
    }

    private void approveMpn(long mpn) {
        qa.put("/manufacturer-parts/" + mpn + "/status", Map.of("status", "APPROVED", "reason", "樣品驗證合格", "version", 1));
    }

    // ---- 階段 ----

    private void phases() {
        for (String phase : List.of("開發", "試產", "量產")) {
            long form = review(lamp, phase);
            submit(pm, form);
            approve(qa, form, "檢查項目已完成。");
            approve(mfg, form, "產線可以配合。");
            approve(lead, form, "同意進入" + phase + "。");
        }
        long form = review(thermostat, "開發");
        submit(pm, form);
        approve(qa, form, "測試計畫已備妥。");
        approve(mfg, form, "現有產線可以生產。");
        approve(lead, form, "同意進入開發。");
    }

    private long review(long product, String phase) {
        String path = "/phase-reviews/subjects/PRODUCT/" + product;
        long target = pm.get(path).path("targets").valueStream().filter(t -> t.path("label").asString().equals(phase)).findFirst()
                .orElseThrow().path("id").asLong();
        long form = pm.post(path, Map.of("targetPhaseId", target, "note", "")).path("formId").asLong();
        for (DemoClient by : List.of(lead, qa, mfg)) {
            by.get("/phase-reviews/" + form).path("checks").valueStream().filter(c -> c.path("canConfirm").asBoolean())
                    .forEach(c -> by.put("/phase-reviews/" + form + "/checks/" + c.path("result").path("itemId").asLong(),
                            Map.of("note", "已確認並歸檔。")));
        }
        return form;
    }

    // ---- 工程變更 ----

    private long request(DemoClient by, String title, String reason, String urgency, String problem, String proposal, String cost,
            String stock, String schedule, String quality) {
        return form(by, lamp, "ECR", title, Map.of("reason_type", reason, "urgency", urgency, "problem", problem, "proposal", proposal,
                "impact_cost", cost, "impact_stock", stock, "impact_schedule", schedule, "impact_quality", quality));
    }

    private void affect(DemoClient by, long form, String kind, String key, String note) {
        by.post("/ecrs/" + form + "/items", Map.of("kind", kind, "id", (kind.equals("PART") ? parts : boms).get(key), "note", note));
    }

    private long approveRequest(DemoClient by, long form) {
        submit(by, form);
        approve(lead, form, "同意變更。");
        approve(qa, form, "品質影響可接受。");
        approve(mfg, form, "產線可以配合。");
        return form;
    }

    private long notice(DemoClient by, long request, String title, String description, int effectiveInDays) {
        return by.post("/ecns", Map.of("ecrId", request, "title", title, "productId", lamp, "attributes", change(description, effectiveInDays)))
                .path("formId").asLong();
    }

    private void task(DemoClient by, long form, String description, String user, int days) {
        by.post("/ecns/" + form + "/tasks", Map.of("description", description, "assigneeId", users.get(user), "dueDate", day(days)));
    }

    private static void complete(DemoClient by, long form, String description, String result) {
        long task = by.get("/ecns/" + form).path("tasks").valueStream().map(t -> t.path("task"))
                .filter(t -> t.path("description").asString().equals(description)).findFirst().orElseThrow().path("id").asLong();
        by.post("/ecns/" + form + "/tasks/" + task + "/complete", Map.of("result", result));
    }

    private void approveNotice(long form, boolean stockCost) {
        approve(lead, form, "變更內容與 ECR 一致。");
        if (programReady && stockCost) {
            waitForTask(pm, form);
            approve(pm, form, "同意庫存處理費用。");
        }
        waitForTask(qa, form);
        approve(qa, form, "驗證結果合格。");
        approve(doc, form, "文件與版次確認無誤。");
    }

    /** 外部程式在背景呼叫，完成後才輪到下一關。 */
    private static void waitForTask(DemoClient by, long form) {
        for (int i = 0; i < PROGRAM_WAIT_SECONDS * 5; i++) {
            if (!by.get("/forms/" + form + "/approval").path("tasks").isEmpty()) {
                return;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("外部程式沒有在 " + PROGRAM_WAIT_SECONDS + " 秒內完成");
    }

    private void changeRequests() {
        // 已結案
        long ecr = request(rd, "檯燈底座容易傾倒", "客戶要求", "一般", "燈臂完全伸展時，輕碰即可能傾倒。", "底座配重由 600 g 增加為 800 g。",
                "每台增加 3 元", "庫存 500 個用完為止", "供應商交期 14 天", "傾倒角度由 8 度提升到 12 度");
        affect(rd, ecr, "PART", "BASE", "配重改為 800 g");
        long ecn = notice(rd, approveRequest(rd, ecr), "底座配重增加為 800 g", "配重由 600 g 改為 800 g，外觀不變。", 1);
        item(rd, ecn, "PART", "BASE", "REVISE", "USE_UP");
        edit(rd, "PART", parts.get("BASE"), "配重增加", c -> c.put("specification", "白色，直徑 180 mm，內含 800 g 配重"));
        task(rd, ecn, "通知供應商更新圖面與報價", "pur", 7);
        submit(rd, ecn);
        approveNotice(ecn, false);
        complete(pur, ecn, "通知供應商更新圖面與報價", "供應商已回覆確認。");
        doc.post("/ecns/" + ecn + "/close");

        // 已發行，還有未完成的執行項目
        ecr = request(rd2, "燈頭組震動測試後鬆脫", "品質改善", "緊急", "震動測試後 20 台中有 3 台燈板鬆脫。", "固定螺絲由 4 顆增加為 6 顆。",
                "每台增加 0.4 元", "不影響", "不影響", "鬆脫率由 15% 降至 0%");
        affect(rd2, ecr, "BOM", "HEAD", "十字盤頭螺絲用量由 4 改為 6");
        ecn = notice(rd2, approveRequest(rd2, ecr), "燈頭組增加固定螺絲", "十字盤頭螺絲由 4 顆增加為 6 顆。", 1);
        item(rd2, ecn, "BOM", "HEAD", "REVISE", null);
        edit(rd2, "BOM", boms.get("HEAD"), "螺絲增加為 6 顆", c -> c.path("lines").forEach(l -> {
            if (l.path("partId").asLong() == parts.get("SCREW")) {
                ((ObjectNode) l).put("quantity", "6");
            }
        }));
        task(rd2, ecn, "更新燈頭組裝作業指導書", "mfg", 5);
        task(rd2, ecn, "重新執行震動測試", "qa", 12);
        submit(rd2, ecn);
        approveNotice(ecn, false);
        complete(mfg, ecn, "更新燈頭組裝作業指導書", "已改版並完成教育訓練。");

        // 已核准，等待燈板的 BOM 申請人確認採用
        ecr = request(rd, "燈珠長時間點亮後光衰", "設計問題", "緊急", "點亮 1,000 小時後亮度下降 12%。", "改用耐高溫燈珠，亮度維持不變。",
                "每台增加 5 元", "庫存 500 片燈板重工", "延後 5 天", "1,000 小時光衰小於 3%");
        affect(rd, ecr, "PART", "LED", "改為耐高溫燈珠");
        ecn = notice(rd, approveRequest(rd, ecr), "燈珠改為耐高溫型", "改用耐高溫燈珠，改善光衰。", 3);
        item(rd, ecn, "PART", "LED", "REVISE", "REWORK");
        edit(rd, "PART", parts.get("LED"), "改為耐高溫型", c -> c.put("specification", "2835 封裝，0.2W，3000K，耐高溫型"));
        task(rd, ecn, "安排 500 片燈板重工", "mfg", 14);
        submit(rd, ecn);
        approveNotice(ecn, true);

        // ECN 草稿；影響兩個產品
        ecr = request(rd, "電源模組待機功耗偏高", "法規要求", "一般", "待機功耗 0.12W，高於新版能效規範。", "調整回授電阻並更換變壓器。",
                "每台增加 1 元", "庫存用完為止", "不影響", "待機功耗降至 0.07W");
        affect(rd, ecr, "PART", "POWER", "待機功耗降至 0.07W");
        notice(rd, approveRequest(rd, ecr), "降低電源模組待機功耗", "檯燈與溫控器共用的電源模組改版。", 30);

        // 已核准，可以建立 ECN
        ecr = request(rd2, "檯燈包裝改用紙塑緩衝材", "法規要求", "一般", "外銷歐盟須減少塑膠包材。", "保麗龍改為紙塑緩衝材。",
                "每台增加 2 元", "保麗龍用完為止", "不影響", "重新執行落下測試");
        affect(rd2, ecr, "BOM", "LAMP", "增加紙塑緩衝材");
        approveRequest(rd2, ecr);

        // 簽核中
        ecr = request(rd, "十字盤頭螺絲改用不鏽鋼", "客戶要求", "一般", "沿海地區客戶反映螺絲生鏽。", "材質改為 SUS304。",
                "每顆增加 0.1 元", "庫存 2 萬顆用完為止", "不影響", "鹽霧測試由 24 小時提升到 96 小時");
        affect(rd, ecr, "PART", "SCREW", "材質改為 SUS304");
        submit(rd, ecr);
        approve(lead, ecr, "兩個產品一起評估。");

        // 已否決
        ecr = request(rd2, "燈頭改用塑膠散熱件", "降低成本", "一般", "鋁製散熱件成本偏高。", "改用導熱塑膠。",
                "每台減少 6 元", "不影響", "開模 30 天", "溫度增加 9 度");
        affect(rd2, ecr, "PART", "HEAD", "散熱件改為導熱塑膠");
        submit(rd2, ecr);
        decide(lead, ecr, "REJECT", "溫度增加後超過規格上限。");
    }

    // ---- 其他狀態的單據 ----

    private void otherForms() throws IOException {
        // 退回後待修正：上蓋外觀圖
        long cover = document(rd, "DRAWING", "溫控器上蓋外觀圖", "thermostat-cover.pdf", "COVER");
        long form = form(rd, thermostat, "DC", "發行溫控器上蓋外觀圖", change("開模使用的外觀圖。", 0));
        rd.post("/changes/" + form + "/items", Map.of("kind", "DOCUMENT", "id", cover, "action", "RELEASE"));
        submit(rd, form);
        decide(lead, form, "RETURN", "請補上拔模角度。");

        // 規格書：尚未送簽
        long spec = document(rd, "SPECIFICATION", "無線微控制器規格書", "controller-spec.pdf", "MCU");
        form = form(rd, thermostat, "DC", "發行微控制器規格書", change("供應商提供的正式規格書。", 0));
        rd.post("/changes/" + form + "/items", Map.of("kind", "DOCUMENT", "id", spec, "action", "RELEASE"));

        // 已取消
        part("BUZZER", "ELE", "BUY", thermostat, "壓電蜂鳴器", "直徑 12 mm，3V，85dB");
        form = form(rd, thermostat, "IC", "新增蜂鳴器", change("低電量時發出提示音。", 0));
        item(rd, form, "PART", "BUZZER", "RELEASE", null);
        rd.post("/forms/" + form + "/cancel", Map.of("reason", "改以螢幕顯示提示，不需要蜂鳴器。"));

        // 溫控器進入試產的審查：草稿，等待確認檢查項目
        String path = "/phase-reviews/subjects/PRODUCT/" + thermostat;
        long target = pm.get(path).path("targets").valueStream().filter(t -> t.path("label").asString().equals("試產")).findFirst()
                .orElseThrow().path("id").asLong();
        pm.post(path, Map.of("targetPhaseId", target, "note", "等待成品 BOM 發行。"));

        // 代理簽核：陳怡君休假，由王志明代為核准
        lead.post("/approval-delegations", Map.of("delegateId", users.get("pm"), "startDate", day(0), "endDate", day(14)));
        part("SENSOR2", "IC", "BUY", thermostat, "溫濕度感測器", "I2C，±0.2°C，防水型");
        form = form(rd, thermostat, "IC", "新增防水型溫濕度感測器", change("浴室使用的機型需要防水的感測器。", 0));
        item(rd, form, "PART", "SENSOR2", "RELEASE", null);
        submit(rd, form);
        approve(pm, form, "代陳怡君核准，規格已確認。");

        // 出庫修改中的零件
        part("STAND", "CAS", "BUY", thermostat, "溫控器壁掛背板", "鍍鋅鋼板，厚度 1.2 mm");
        rd.post("/versions/PART/" + revision(rd, "parts", parts.get("STAND")) + "/checkout");
    }
}
