package com.freeplm.search;

import com.freeplm.search.AdvancedMapper.AttributeRow;
import com.freeplm.search.SearchField.Choice;
import com.freeplm.search.SearchField.Reference;
import com.freeplm.search.SearchField.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** 各資料種類的資料來源與欄位。自訂屬性依目前的設定加入，因此新增屬性後不需要修改程式。 */
@Component
class SearchFields {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_]+");
    private static final List<Choice> STATES = List.of(new Choice("DRAFT", "草稿"), new Choice("IN_REVIEW", "審核中"),
            new Choice("PENDING", "待生效"), new Choice("CURRENT", "現行"), new Choice("SUPERSEDED", "已被取代"),
            new Choice("OBSOLETE", "已停用"));
    /** 代碼與 StateCategory 相同。 */
    private static final List<Choice> CATEGORIES = List.of(new Choice("DRAFT", "草稿"), new Choice("IN_REVIEW", "簽核中"),
            new Choice("APPROVED", "已核准"), new Choice("IN_PROGRESS", "執行中"), new Choice("COMPLETED", "完成"),
            new Choice("TERMINATED", "終止"));
    private static final List<Choice> DOCUMENT_TYPES = List.of(new Choice("DRAWING", "圖面"),
            new Choice("SPECIFICATION", "規格書"), new Choice("TEST_REPORT", "測試報告"), new Choice("OTHER", "其他"));
    private static final List<Choice> RUN_STATES = List.of(new Choice("ACTIVE", "進行中"), new Choice("PAUSED", "暫停"),
            new Choice("CANCELLED", "已取消"), new Choice("CLOSED", "已結案"));
    private static final List<Choice> SOURCES = List.of(new Choice("MAKE", "自製"), new Choice("BUY", "外購"));
    private static final List<Choice> SCOPES = List.of(new Choice("COMMON", "共用"), new Choice("DEDICATED", "產品專用"));

    private static final List<Choice> MPN_STATUSES = List.of(new Choice("EVALUATING", "評估中"), new Choice("APPROVED", "已核准"),
            new Choice("DISABLED", "已停用"));

    private static final String PART_PRODUCTS = "SELECT product_id AS v FROM part_product WHERE part_id = ";

    private final AdvancedMapper mapper;

    static String stateLabel(String state) {
        return STATES.stream().filter(s -> s.value().equals(state)).map(Choice::label).findFirst().orElse(state);
    }

    SearchFields(AdvancedMapper mapper) {
        this.mapper = mapper;
    }

    /** 資料列的查詢：id、revision_id、rev_seq、version、code、name、state、latest，以及各欄位使用的內容。 */
    String source(SearchKind type) {
        return switch (type) {
            case PART -> versioned("part", "p.part_number", "r.name",
                    ", r.specification, r.source, p.scope, p.category_id, p.created_by", "");
            case BOM -> versioned("bom", "h.part_number", "n.name", ", r.description, p.created_by, p.part_id", """
                    JOIN part h ON h.id = p.part_id
                    JOIN LATERAL (SELECT name FROM part_revision WHERE part_id = h.id ORDER BY rev_seq DESC LIMIT 1) n ON true
                    """);
            case DOCUMENT -> versioned("document", "p.document_number", "r.name", ", p.type, p.created_by", "");
            // 內建單據的固定屬性存在專屬的資料表，與自訂屬性合併後以相同方式查詢
            case FORM -> """
                    SELECT f.id, NULL::bigint AS revision_id, 1 AS rev_seq, NULL::text AS version, f.form_number AS code,
                           f.title AS name, NULL::text AS state, true AS latest, t.id AS type_id, v.name AS type_name,
                           f.state_code, s.label AS state_label, s.category, f.owner_id, f.product_id, f.project_id,
                           r.effective_date, f.created_at, f.updated_at, f.closed_at,
                           f.attributes || COALESCE(to_jsonb(r), '{}') || COALESCE(to_jsonb(e), '{}')
                               || COALESCE(jsonb_build_object('note', w.note), '{}') AS attributes
                    FROM form f JOIN form_type_version v ON v.id = f.type_version_id JOIN form_type t ON t.id = v.form_type_id
                    JOIN form_state s ON s.type_version_id = f.type_version_id AND s.state_code = f.state_code
                    LEFT JOIN release_form r ON r.form_id = f.id LEFT JOIN ecr e ON e.form_id = f.id
                    LEFT JOIN phase_review w ON w.form_id = f.id
                    """;
            case SUPPLIER -> """
                    SELECT id, NULL::bigint AS revision_id, 1 AS rev_seq, NULL::text AS version, code, name, NULL::text AS state,
                           true AS latest, contact, is_manufacturer, is_supplier, active, created_at, updated_at
                    FROM company
                    """;
            case PRODUCT -> subject("product", ", p.description");
            case PROJECT -> subject("project", ", p.run_state, p.start_date, p.end_date");
        };
    }

    private static String subject(String table, String extra) {
        return """
                SELECT p.id, NULL::bigint AS revision_id, 1 AS rev_seq, NULL::text AS version, p.code, p.name, NULL::text AS state,
                       true AS latest, h.code AS phase, h.label AS phase_label, p.created_at, p.updated_at%s
                FROM %s p JOIN lifecycle_phase h ON h.id = p.phase_id
                """.formatted(extra, table);
    }

    /** 零件、BOM 與文件的結構相同，差異為資料表名稱與額外的內容。 */
    private static String versioned(String table, String code, String name, String extra, String join) {
        return """
                SELECT p.id, r.id AS revision_id, r.rev_seq,
                       CASE WHEN r.status = 'RELEASED' THEN r.rev ELSE r.rev || '.' || r.iteration_no END AS version,
                       %2$s AS code, %3$s AS name,
                       CASE WHEN EXISTS (SELECT 1 FROM %1$s_revision x WHERE x.%1$s_id = p.id AND x.status = 'RELEASED'
                                         AND x.rev_seq > r.rev_seq AND x.effective_from <= #{q.today}) THEN 'SUPERSEDED'
                            WHEN p.obsolete_from <= #{q.today} THEN 'OBSOLETE'
                            WHEN r.status = 'RELEASED' AND r.effective_from > #{q.today} THEN 'PENDING'
                            WHEN r.status = 'RELEASED' THEN 'CURRENT' ELSE r.status END AS state,
                       NOT EXISTS (SELECT 1 FROM %1$s_revision x WHERE x.%1$s_id = p.id AND x.rev_seq > r.rev_seq) AS latest,
                       (SELECT x.rev FROM %1$s_revision x WHERE x.%1$s_id = p.id AND x.status = 'RELEASED'
                        AND x.effective_from <= #{q.today} ORDER BY x.rev_seq DESC LIMIT 1) AS current_rev,
                       r.effective_from, r.attributes, r.updated_at, o.checked_out_by, o.checked_out_at%4$s
                FROM %1$s p JOIN %1$s_revision r ON r.%1$s_id = p.id %5$s
                LEFT JOIN checkout o ON o.%1$s_revision_id = r.id
                """.formatted(table, code, name, extra, join);
    }

    List<SearchField> of(SearchKind type, Long formTypeId) {
        List<SearchField> fields = new ArrayList<>();
        fields.add(SearchField.text("code", switch (type) {
            case PART, BOM -> "料號";
            case DOCUMENT -> "文件編號";
            case FORM -> "單據編號";
            default -> "代碼";
        }, "q.code"));
        fields.add(SearchField.text("name", type == SearchKind.FORM ? "標題" : "名稱", "q.name"));
        switch (type) {
            case PART -> {
                fields.add(SearchField.text("specification", "規格", "q.specification"));
                fields.add(category());
                fields.add(SearchField.choice("source", "來源", SOURCES, "q.source"));
                fields.add(SearchField.choice("scope", "歸屬", SCOPES, "q.scope"));
                fields.add(SearchField.references("product", "適用產品", Reference.PRODUCT, PART_PRODUCTS + "q.id"));
                fields.add(SearchField.references("manufacturer", "製造商", Reference.COMPANY,
                        "SELECT DISTINCT manufacturer_id AS v FROM manufacturer_part WHERE part_id = q.id"));
                fields.add(SearchField.texts("mpn", "製造商料號", "SELECT mpn AS v FROM manufacturer_part WHERE part_id = q.id"));
                fields.add(SearchField.choices("mpnStatus", "製造商料號狀態", MPN_STATUSES,
                        "SELECT DISTINCT status AS v FROM manufacturer_part WHERE part_id = q.id"));
                addVersionFields(fields);
                addAttributes(fields, "PART");
            }
            case BOM -> {
                fields.add(SearchField.text("description", "說明", "q.description"));
                fields.add(SearchField.references("component", "子零件與替代料", Reference.PART,
                        "SELECT DISTINCT part_id AS v FROM bom_component WHERE bom_revision_id = q.revision_id"));
                fields.add(SearchField.references("product", "適用產品", Reference.PRODUCT, PART_PRODUCTS + "q.part_id"));
                addVersionFields(fields);
                addAttributes(fields, "BOM");
            }
            case DOCUMENT -> {
                fields.add(SearchField.choice("type", "類型", DOCUMENT_TYPES, "q.type"));
                fields.add(SearchField.references("part", "關聯零件", Reference.PART,
                        "SELECT part_id AS v FROM part_document WHERE document_id = q.id"));
                fields.add(SearchField.references("product", "適用產品", Reference.PRODUCT, "SELECT DISTINCT y.product_id AS v "
                        + "FROM part_document x JOIN part_product y ON y.part_id = x.part_id WHERE x.document_id = q.id"));
                fields.add(SearchField.texts("file", "檔名", "SELECT s.original_name AS v FROM document_file x "
                        + "JOIN stored_file s ON s.id = x.stored_file_id WHERE x.document_revision_id = q.revision_id"));
                addVersionFields(fields);
                addAttributes(fields, "DOCUMENT");
            }
            case FORM -> addFormFields(fields, formTypeId);
            case PRODUCT -> {
                fields.add(SearchField.text("description", "說明", "q.description"));
                addSubjectFields(fields, type, "product_id");
            }
            case SUPPLIER -> {
                fields.add(yesNo("manufacturer", "製造商", "q.is_manufacturer"));
                fields.add(yesNo("supplier", "供應商", "q.is_supplier"));
                fields.add(yesNo("active", "啟用", "q.active"));
                fields.add(SearchField.text("contact", "聯絡資訊", "q.contact"));
                fields.add(SearchField.time("createdAt", "建立日期", "q.created_at"));
                fields.add(SearchField.time("updatedAt", "最後修改日期", "q.updated_at"));
            }
            case PROJECT -> {
                fields.add(SearchField.choice("runState", "執行狀態", RUN_STATES, "q.run_state"));
                fields.add(SearchField.date("startDate", "開始日期", "q.start_date"));
                fields.add(SearchField.date("endDate", "結束日期", "q.end_date"));
                fields.add(SearchField.references("product", "對應產品", Reference.PRODUCT,
                        "SELECT product_id AS v FROM project_product WHERE project_id = q.id"));
                addSubjectFields(fields, type, "project_id");
            }
        }
        return fields;
    }

    private static SearchField yesNo(String key, String label, String value) {
        return SearchField.choice(key, label, List.of(new Choice("true", "是"), new Choice("false", "否")), value + "::text");
    }

    private void addSubjectFields(List<SearchField> fields, SearchKind type, String teamColumn) {
        fields.add(SearchField.choice("phase", "階段", mapper.findPhases(type.name()), "q.phase").displayAs("q.phase_label"));
        fields.add(SearchField.references("member", "團隊成員", Reference.PERSON,
                "SELECT DISTINCT user_id AS v FROM team_member WHERE left_on IS NULL AND " + teamColumn + " = q.id"));
        fields.add(SearchField.time("createdAt", "建立日期", "q.created_at"));
        fields.add(SearchField.time("updatedAt", "最後修改日期", "q.updated_at"));
    }

    private static void addVersionFields(List<SearchField> fields) {
        // 改版中的資料同時有草稿與現行版次，以「現行」搜尋時也要找得到
        fields.add(new SearchField("state", "狀態", Type.CHOICE, null, STATES, "SELECT q.state AS v UNION SELECT 'CURRENT' "
                + "WHERE NOT #{q.includeOld} AND q.current_rev IS NOT NULL AND q.state IN ('DRAFT', 'IN_REVIEW', 'PENDING')",
                true, "q.state"));
        fields.add(SearchField.text("currentRev", "現行版次", "q.current_rev"));
        fields.add(SearchField.date("effectiveFrom", "生效日", "q.effective_from"));
        fields.add(SearchField.reference("checkedOutBy", "出庫者", Reference.PERSON, "q.checked_out_by"));
        fields.add(SearchField.time("checkedOutAt", "出庫日期", "q.checked_out_at"));
        fields.add(SearchField.reference("createdBy", "建立者", Reference.PERSON, "q.created_by"));
        fields.add(SearchField.time("updatedAt", "最後修改日期", "q.updated_at"));
    }

    private void addFormFields(List<SearchField> fields, Long typeId) {
        if (typeId == null) {
            fields.add(SearchField.choice("type", "單據類型", mapper.findFormTypes(), "q.type_id::text").displayAs("q.type_name"));
        }
        fields.add(SearchField.choice("category", "進度", CATEGORIES, "q.category"));
        fields.add(typeId == null ? SearchField.text("state", "狀態", "q.state_label")
                : SearchField.choice("state", "狀態", mapper.findFormStates(typeId), "q.state_code").displayAs("q.state_label"));
        fields.add(SearchField.reference("owner", "申請人", Reference.PERSON, "q.owner_id"));
        fields.add(SearchField.reference("product", "負責產品", Reference.PRODUCT, "q.product_id"));
        fields.add(SearchField.reference("project", "負責專案", Reference.PROJECT, "q.project_id"));
        fields.add(SearchField.texts("item", "受影響項目", """
                SELECT DISTINCT COALESCE(p.part_number, d.document_number)::text AS v FROM form_subject i
                LEFT JOIN bom b ON b.id = i.bom_id LEFT JOIN part p ON p.id = COALESCE(i.part_id, b.part_id)
                LEFT JOIN document d ON d.id = i.document_id WHERE i.form_id = q.id"""));
        fields.add(SearchField.date("effectiveDate", "生效日", "q.effective_date"));
        fields.add(SearchField.time("createdAt", "建立日期", "q.created_at"));
        fields.add(SearchField.time("updatedAt", "最後修改日期", "q.updated_at"));
        fields.add(SearchField.time("closedAt", "結案日期", "q.closed_at"));
        if (typeId != null) {
            mapper.findFormAttributes(typeId).forEach(a -> fields.add(attribute(a)));
        }
    }

    private void addAttributes(List<SearchField> fields, String target) {
        mapper.findAttributes(target).forEach(a -> fields.add(attribute(a)));
    }

    private static SearchField category() {
        return new SearchField("category", "分類（含下層）", Type.REFERENCE, Reference.CATEGORY, null, """
                WITH RECURSIVE up AS (SELECT id, parent_id FROM part_category WHERE id = q.category_id
                    UNION SELECT c.id, c.parent_id FROM part_category c JOIN up ON c.id = up.parent_id)
                SELECT id::text AS v FROM up""", true, Reference.CATEGORY.label("q.category_id"));
    }

    /** 內容的格式與屬性目前的類型不同時視為空白。 */
    private static SearchField attribute(AttributeRow a) {
        if (!KEY.matcher(a.key()).matches()) {
            throw new IllegalStateException("屬性代碼不正確：" + a.key());
        }
        String key = "a:" + a.key();
        String raw = "NULLIF(q.attributes ->> '" + a.key() + "', '')";
        String number = "(CASE WHEN jsonb_typeof(q.attributes -> '" + a.key() + "') = 'number' THEN (" + raw + ")::numeric END)";
        return switch (a.dataType()) {
            case "TEXT", "LONG_TEXT" -> SearchField.text(key, a.label(), raw);
            case "NUMBER" -> SearchField.number(key, a.label(), number);
            case "DATE" -> SearchField.date(key, a.label(),
                    "(CASE WHEN " + raw + " ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' THEN (" + raw + ")::date END)");
            case "SELECT" -> SearchField.choice(key, a.label(), choices(a.options()), raw);
            case "ATTACHMENT" -> SearchField.texts(key, a.label(), "SELECT s.original_name AS v FROM form_attachment x "
                    + "JOIN stored_file s ON s.id = x.stored_file_id WHERE x.form_id = q.id AND x.field_key = '" + a.key() + "'");
            default -> SearchField.reference(key, a.label(), Reference.valueOf(a.dataType()), number + "::bigint");
        };
    }

    /** 零件等屬性的選項為陣列，單據屬性的選項在 choices。 */
    private static List<Choice> choices(JsonNode options) {
        return (options.isArray() ? options : options.path("choices")).valueStream()
                .map(o -> new Choice(o.asString(), o.asString())).toList();
    }
}
