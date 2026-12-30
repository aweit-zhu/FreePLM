package com.freeplm.search;

import com.freeplm.search.AdvancedQuery.Operator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 進階搜尋可以使用的欄位。SQL 只由程式產生，使用者的輸入一律以參數傳入。
 *
 * @param value   單一內容的 SQL，或 multiple 時傳回多筆內容（欄位名稱為 v）的查詢；資料列的別名為 q。CHOICE 與 REFERENCE 的內容為文字
 * @param display 顯示文字的 SQL；null 時顯示 value。CHOICE 再轉換為選項名稱
 */
record SearchField(String key, String label, Type type, Reference reference, List<Choice> choices, String value,
        boolean multiple, String display) {

    enum Type {
        TEXT(Operator.CONTAINS, Operator.NOT_CONTAINS, Operator.EQ, Operator.NE),
        NUMBER(Operator.EQ, Operator.NE, Operator.GT, Operator.GE, Operator.LT, Operator.LE),
        DATE(Operator.EQ, Operator.GE, Operator.LE, Operator.OLDER, Operator.WITHIN),
        CHOICE(Operator.EQ, Operator.NE),
        REFERENCE(Operator.EQ, Operator.NE);

        private final Set<Operator> operators;

        Type(Operator... operators) {
            this.operators = Set.of(operators);
        }

        boolean supports(Operator o) {
            return !o.needsValue() || operators.contains(o);
        }
    }

    /** 引用的資料與其顯示名稱。 */
    enum Reference {
        PERSON("(SELECT x.display_name FROM app_user x WHERE x.id = %s)"),
        PART("(SELECT x.part_number || ' ' || r.name FROM part x JOIN part_revision r ON r.part_id = x.id "
                + "WHERE x.id = %s ORDER BY r.rev_seq DESC LIMIT 1)"),
        BOM("(SELECT x.part_number || ' ' || r.name FROM bom b JOIN part x ON x.id = b.part_id "
                + "JOIN part_revision r ON r.part_id = x.id WHERE b.id = %s ORDER BY r.rev_seq DESC LIMIT 1)"),
        DOCUMENT("(SELECT x.document_number || ' ' || r.name FROM document x JOIN document_revision r ON r.document_id = x.id "
                + "WHERE x.id = %s ORDER BY r.rev_seq DESC LIMIT 1)"),
        PRODUCT("(SELECT x.code || ' ' || x.name FROM product x WHERE x.id = %s)"),
        PROJECT("(SELECT x.code || ' ' || x.name FROM project x WHERE x.id = %s)"),
        FORM("(SELECT x.form_number || ' ' || x.title FROM form x WHERE x.id = %s)"),
        COMPANY("(SELECT x.code || ' ' || x.name FROM company x WHERE x.id = %s)"),
        CATEGORY("(SELECT x.code || ' ' || x.name FROM part_category x WHERE x.id = %s)");

        private final String label;

        Reference(String label) {
            this.label = label;
        }

        /** 資料已刪除時為 null。 */
        String label(String id) {
            return label.formatted(id);
        }
    }

    record Choice(String value, String label) {
    }

    static SearchField text(String key, String label, String value) {
        return new SearchField(key, label, Type.TEXT, null, null, value, false, null);
    }

    /** rows 傳回欄位名稱為 v 的多筆文字。 */
    static SearchField texts(String key, String label, String rows) {
        return new SearchField(key, label, Type.TEXT, null, null, rows, true, joined(rows));
    }

    static SearchField number(String key, String label, String value) {
        return new SearchField(key, label, Type.NUMBER, null, null, value, false, null);
    }

    static SearchField date(String key, String label, String value) {
        return new SearchField(key, label, Type.DATE, null, null, value, false, null);
    }

    static SearchField time(String key, String label, String value) {
        return date(key, label, "(" + value + " AT TIME ZONE 'Asia/Taipei')::date");
    }

    static SearchField choice(String key, String label, List<Choice> choices, String value) {
        return new SearchField(key, label, Type.CHOICE, null, choices, value, false, null);
    }

    /** rows 傳回欄位名稱為 v 的多筆代碼。 */
    static SearchField choices(String key, String label, List<Choice> choices, String rows) {
        String names = choices.stream().map(c -> "WHEN '" + c.value() + "' THEN '" + c.label() + "'").collect(Collectors.joining(" "));
        return new SearchField(key, label, Type.CHOICE, null, choices, rows, true,
                joined("SELECT CASE i.v " + names + " END AS v FROM (" + rows + ") i"));
    }

    static SearchField reference(String key, String label, Reference reference, String id) {
        return new SearchField(key, label, Type.REFERENCE, reference, null, "(" + id + ")::text", false, reference.label(id));
    }

    /** rows 傳回欄位名稱為 v 的多筆 id。 */
    static SearchField references(String key, String label, Reference reference, String rows) {
        return new SearchField(key, label, Type.REFERENCE, reference, null, "SELECT i.v::text AS v FROM (" + rows + ") i", true,
                joined("SELECT " + reference.label("i.v") + " AS v FROM (" + rows + ") i"));
    }

    SearchField displayAs(String sql) {
        return new SearchField(key, label, type, reference, choices, value, multiple, sql);
    }

    private static String joined(String rows) {
        return "(SELECT string_agg(j.v, '、' ORDER BY j.v) FROM (" + rows + ") j)";
    }
}
