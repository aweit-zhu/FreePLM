package com.freeplm.search;

import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.Decimals;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.excel.ExcelWriter;
import com.freeplm.excel.ExcelWriter.Heading;
import com.freeplm.search.AdvancedMapper.Row;
import com.freeplm.search.AdvancedMapper.Statement;
import com.freeplm.search.AdvancedQuery.Match;
import com.freeplm.search.AdvancedQuery.Operator;
import com.freeplm.search.AdvancedQuery.Rule;
import com.freeplm.search.SearchField.Choice;
import com.freeplm.search.SearchField.Reference;
import com.freeplm.search.SearchField.Type;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 以條件組合查詢一種資料。 */
@Service
class AdvancedSearchService {

    /** values 以欄位代碼為鍵，沒有內容的欄位不列出。 */
    record Found(long id, Long revisionId, String version, String code, String name, String state, boolean latest,
            Map<String, String> values) {
    }

    private static final int MAX_DAYS = 36500;

    private final AdvancedMapper mapper;
    private final SearchFields fields;

    AdvancedSearchService(AdvancedMapper mapper, SearchFields fields) {
        this.mapper = mapper;
        this.fields = fields;
    }

    @Transactional(readOnly = true)
    public List<SearchField> fields(SearchKind type, Long formTypeId) {
        return fields.of(type, type == SearchKind.FORM ? formTypeId : null);
    }

    @Transactional(readOnly = true)
    public List<Choice> formTypes() {
        return mapper.findFormTypes();
    }

    @Transactional(readOnly = true)
    public PageResult<Found> search(AdvancedQuery query, PageQuery page, long userId) {
        Map<String, SearchField> known = known(query);
        List<SearchField> columns = columns(query, known);
        Statement statement = build(query, known, columns, userId);
        return PageResult.of(find(statement, columns, page.size(), page.offset()), mapper.count(statement), page);
    }

    /** 符合條件的全部資料，欄位與順序和畫面相同。 */
    @Transactional(readOnly = true)
    public void export(AdvancedQuery query, long userId, HttpServletResponse response) throws IOException {
        Map<String, SearchField> known = known(query);
        boolean versioned = query.type() == SearchKind.PART || query.type() == SearchKind.BOM || query.type() == SearchKind.DOCUMENT;
        // 有版次的資料已經有狀態欄
        List<SearchField> columns = columns(query, known).stream().filter(c -> !versioned || !c.key().equals("state")).toList();
        Statement statement = build(query, known, columns, userId);
        ExcelWriter.requireExportable(mapper.count(statement));
        List<Found> found = find(statement, columns, ExcelWriter.MAX_ROWS, 0);

        List<Heading> headings = new ArrayList<>(List.of(new Heading(known.get("code").label(), 20), new Heading(known.get("name").label(), 34)));
        if (versioned) {
            headings.addAll(List.of(new Heading("版次", 8), new Heading("狀態", 12)));
        }
        columns.forEach(c -> headings.add(new Heading(c.label().replace("（含下層）", ""), c.type() == Type.TEXT ? 30 : 16)));
        List<List<Object>> rows = found.stream().map(f -> {
            List<Object> row = new ArrayList<>(List.of(f.code(), f.name()));
            if (versioned) {
                row.add(f.version());
                row.add(f.state() == null ? null : SearchFields.stateLabel(f.state()));
            }
            columns.forEach(c -> {
                String text = f.values().get(c.key());
                Object number = c.type() == Type.NUMBER && text != null ? Decimals.parse(text) : null;
                row.add(number == null ? text : number);
            });
            return row;
        }).toList();
        ExcelWriter.export(query.type().label() + "搜尋結果", List.of("共 " + rows.size() + " 筆"), headings, rows, response);
    }

    /** 顯示欄位可能已被移除，不影響查到的資料，因此略過。 */
    private static List<SearchField> columns(AdvancedQuery query, Map<String, SearchField> known) {
        return query.columns().stream().distinct().map(known::get).filter(Objects::nonNull).toList();
    }

    private List<Found> find(Statement statement, List<SearchField> columns, int limit, int offset) {
        return mapper.find(statement, limit, offset).stream().map(r -> new Found(r.id(), r.revisionId(), r.version(), r.code(),
                r.name(), r.state(), r.latest(), values(columns, r.values()))).toList();
    }

    /** 儲存前檢查條件是否可以執行。 */
    @Transactional(readOnly = true)
    public void check(AdvancedQuery query, long userId) {
        build(query, known(query), List.of(), userId);
    }

    /** 各條件內容的顯示名稱，順序與條件相同；不是引用其他資料或已刪除時為 null。 */
    @Transactional(readOnly = true)
    public List<String> labels(AdvancedQuery query) {
        Map<String, SearchField> known = known(query);
        List<String> labels = new ArrayList<>();
        for (Rule r : query.rules()) {
            SearchField f = known.get(r.field());
            Long id = f != null && f.type() == Type.REFERENCE ? id(r.value()) : null;
            labels.add(id == null ? null : mapper.findLabel(f.reference().label("#{id}"), id));
        }
        return labels;
    }

    private Map<String, SearchField> known(AdvancedQuery query) {
        return fields(query.type(), query.formTypeId()).stream().collect(Collectors.toMap(SearchField::key, f -> f));
    }

    private Statement build(AdvancedQuery query, Map<String, SearchField> known, List<SearchField> columns, long userId) {
        Map<String, Object> params = new HashMap<>();
        List<FieldError> errors = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        for (int i = 0; i < query.rules().size(); i++) {
            Rule rule = query.rules().get(i);
            SearchField field = known.get(rule.field());
            Object value = field == null ? null : value(field, rule, userId);
            String problem = field == null ? "使用的欄位已不能搜尋，請移除或重新選擇"
                    : !field.type().supports(rule.operator()) ? "「" + field.label() + "」不能使用這個比較方式"
                    : rule.operator().needsValue() && value == null ? "「" + field.label() + "」" + expected(field, rule.operator()) : null;
            if (problem != null) {
                errors.add(new FieldError("rules[" + i + "]", "invalid_rule", "第 " + (i + 1) + " 個條件：" + problem));
                continue;
            }
            params.put("p" + i, value);
            conditions.add("(" + condition(field, rule.operator(), "#{q.params.p" + i + "}") + ")");
        }
        if (!errors.isEmpty()) {
            // 略過無法使用的條件會查出過多資料，因此不執行
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "invalid_search", "有條件無法使用", errors);
        }
        List<String> where = new ArrayList<>();
        if (!query.includeOld()) {
            where.add("q.latest");
        }
        if (query.type() == SearchKind.FORM && query.formTypeId() != null) {
            params.put("typeId", query.formTypeId());
            where.add("q.type_id = #{q.params.typeId}");
        }
        if (!conditions.isEmpty()) {
            where.add("(" + String.join(query.match() == Match.ALL ? " AND " : " OR ", conditions) + ")");
        }
        String values = columns.isEmpty() ? "'{}'::jsonb" : "jsonb_build_object(" + columns.stream()
                .map(c -> "'" + c.key() + "', (" + display(c) + ")::text").collect(Collectors.joining(", ")) + ")";
        SearchField sort = query.sort() == null ? null : known.get(query.sort());
        String order = (sort == null ? "q.code" : sort.type() == Type.NUMBER || sort.type() == Type.DATE ? sort.value() : display(sort))
                + (query.descending() ? " DESC" : "") + " NULLS LAST, q.code, q.id, q.rev_seq DESC";
        return new Statement(fields.source(query.type()), where.isEmpty() ? "true" : String.join(" AND ", where), values, order,
                params, BusinessDate.today(), query.includeOld());
    }

    private static String display(SearchField f) {
        return f.display() == null ? f.value() : f.display();
    }

    /** 「不包含」與「不等於」包含沒有內容的資料；有多筆內容時，須全部不符合。 */
    private static String condition(SearchField f, Operator operator, String param) {
        return switch (operator) {
            case EMPTY -> f.multiple() ? "NOT EXISTS (" + f.value() + ")"
                    : f.type() == Type.TEXT ? "COALESCE(" + f.value() + ", '') = ''" : f.value() + " IS NULL";
            case NOT_EMPTY -> "NOT (" + condition(f, Operator.EMPTY, param) + ")";
            case NE -> "(" + condition(f, Operator.EQ, param) + ") IS NOT TRUE";
            case NOT_CONTAINS -> "(" + condition(f, Operator.CONTAINS, param) + ") IS NOT TRUE";
            default -> f.multiple() ? "EXISTS (SELECT 1 FROM (" + f.value() + ") m WHERE " + compare(f, "m.v", operator, param) + ")"
                    : compare(f, f.value(), operator, param);
        };
    }

    private static String compare(SearchField f, String value, Operator operator, String param) {
        if (f.type() == Type.TEXT) {
            return operator == Operator.EQ ? "normalize_text(" + value + ") = normalize_text(" + param + ")"
                    : "strpos(normalize_text(" + value + "), normalize_text(" + param + ")) > 0";
        }
        return switch (operator) {
            case GT -> value + " > " + param;
            case GE -> value + " >= " + param;
            case LT, OLDER -> value + " < " + param;
            case LE -> value + " <= " + param;
            case WITHIN -> value + " BETWEEN " + param + " AND #{q.today}";
            default -> value + " = " + param;
        };
    }

    /** 轉換為查詢參數，內容不正確時回傳 null。 */
    private static Object value(SearchField f, Rule rule, long userId) {
        String text = Texts.orNull(rule.value());
        if (text == null) {
            return null;
        }
        return switch (f.type()) {
            case TEXT, CHOICE -> text;
            case NUMBER -> Decimals.parse(text);
            case REFERENCE -> {
                Long id = f.reference() == Reference.PERSON && text.equals(AdvancedQuery.ME) ? Long.valueOf(userId) : id(text);
                yield id == null ? null : id.toString();
            }
            case DATE -> relative(rule.operator()) ? daysAgo(id(text)) : date(text);
        };
    }

    private static boolean relative(Operator o) {
        return o == Operator.OLDER || o == Operator.WITHIN;
    }

    private static LocalDate daysAgo(Long days) {
        return days == null || days > MAX_DAYS ? null : BusinessDate.today().minusDays(days);
    }

    private static LocalDate date(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String expected(SearchField f, Operator operator) {
        return switch (f.type()) {
            case TEXT -> "請輸入內容";
            case CHOICE, REFERENCE -> "請選擇內容";
            case NUMBER -> "請輸入數字";
            case DATE -> relative(operator) ? "請輸入天數" : "請選擇日期";
        };
    }

    private static Long id(String text) {
        return text != null && text.matches("[0-9]{1,18}") ? Long.valueOf(text) : null;
    }

    private static Map<String, String> values(List<SearchField> columns, JsonNode row) {
        Map<String, String> result = new LinkedHashMap<>();
        for (SearchField c : columns) {
            String text = row.path(c.key()).isString() ? row.path(c.key()).asString() : "";
            if (!text.isEmpty()) {
                result.put(c.key(), c.choices() == null ? text : c.choices().stream().filter(o -> o.value().equals(text))
                        .map(Choice::label).findFirst().orElse(text));
            }
        }
        return result;
    }
}
