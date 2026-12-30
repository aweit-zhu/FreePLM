package com.freeplm.form;

import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.Decimals;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormConfig.FieldOptions;
import com.freeplm.form.FormConfig.RequiredAt;
import com.freeplm.form.FormMapper.Reference;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 單據自訂屬性的檢查與顯示。內容以屬性代碼為鍵，存於 form.attributes。 */
@Component
class FormAttributes {

    /** value 為送回編輯畫面的內容；text 為顯示文字，引用的資料已刪除時為 null。 */
    record FieldValue(String value, String text) {
    }

    private final FormMapper mapper;

    FormAttributes(FormMapper mapper) {
        this.mapper = mapper;
    }

    /** 檢查使用者填寫的內容，錯誤加入 errors。空白代表清除；沒有送出的屬性維持原狀。 */
    ObjectNode merge(FormConfig config, Map<String, String> submitted, JsonNode current, List<FieldError> errors) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        current.propertyStream().forEach(e -> result.set(e.getKey(), e.getValue()));
        Map<String, Field> fields = config.fields().stream().filter(Field::stored).collect(Collectors.toMap(Field::key, f -> f));
        (submitted == null ? Map.<String, String>of() : submitted).forEach((key, text) -> {
            Field f = fields.get(key);
            if (f == null) {
                errors.add(new FieldError("attributes." + key, "unknown_field", "這種單據沒有屬性「" + key + "」"));
            } else if (text == null || text.isBlank()) {
                result.remove(key);
            } else {
                String problem = put(result, f, text.strip());
                if (problem != null) {
                    errors.add(new FieldError("attributes." + key, "invalid_attribute", f.label() + problem));
                }
            }
        });
        for (Field f : fields.values()) {
            if (f.requiredAt() == RequiredAt.CREATE && !result.has(f.key())
                    && errors.stream().noneMatch(e -> e.field().equals("attributes." + f.key()))) {
                errors.add(missing(f));
            }
        }
        return result;
    }

    /** 送簽時尚未填寫的必填屬性。attachedKeys 為已有附件的附件屬性。 */
    List<FieldError> missingAtSubmit(FormConfig config, JsonNode values, Set<String> attachedKeys) {
        return config.fields().stream().filter(f -> !f.locked() && f.requiredAt() != RequiredAt.OPTIONAL)
                .filter(f -> f.dataType() == FieldType.ATTACHMENT ? !attachedKeys.contains(f.key()) : !values.has(f.key()))
                .map(FormAttributes::missing).toList();
    }

    private static FieldError missing(Field f) {
        return new FieldError("attributes." + f.key(), "required", "請填寫「" + f.label() + "」");
    }

    /** 寫入一個內容，格式不正確時回傳說明。 */
    private String put(ObjectNode result, Field f, String text) {
        FieldOptions o = f.options();
        switch (f.dataType()) {
            case TEXT, LONG_TEXT -> {
                int limit = o.maxLength() == null ? FormConfigRules.maxLength(f.dataType()) : o.maxLength();
                if (text.length() > limit) {
                    return "最多 " + limit + " 個字";
                }
                result.put(f.key(), text);
            }
            case SELECT -> {
                if (!o.choices().contains(text)) {
                    return "沒有「" + text + "」這個選項";
                }
                result.put(f.key(), text);
            }
            case DATE -> {
                try {
                    result.put(f.key(), LocalDate.parse(text).toString());
                } catch (DateTimeParseException e) {
                    return "須為日期，例如 2027-01-31";
                }
            }
            case NUMBER -> {
                BigDecimal n = Decimals.parse(text);
                if (n == null) {
                    return "須為 " + Decimals.MAX_DIGITS + " 位數以內的數字";
                }
                if (o.min() != null && n.compareTo(o.min()) < 0 || o.max() != null && n.compareTo(o.max()) > 0) {
                    return o.min() == null ? "不能大於 " + o.max().toPlainString()
                            : o.max() == null ? "不能小於 " + o.min().toPlainString()
                            : "須介於 " + o.min().toPlainString() + " 與 " + o.max().toPlainString();
                }
                result.put(f.key(), n);
            }
            default -> {
                return putReference(result, f, text);
            }
        }
        return null;
    }

    private String putReference(ObjectNode result, Field f, String text) {
        long id;
        try {
            id = Long.parseLong(text);
        } catch (NumberFormatException e) {
            return "的內容不正確，請重新選擇";
        }
        JsonNode current = result.get(f.key());
        if (current != null && current.asLong() == id) {
            return null;
        }
        List<Reference> found = mapper.findReferences(f.dataType(), List.of(id));
        if (found.isEmpty() || !found.get(0).active()) {
            return "選擇的" + f.dataType().label() + "不存在或已停用";
        }
        result.put(f.key(), id);
        return null;
    }

    /** 整理多份內容的顯示文字，引用的資料一次查詢。結果與 values 的順序相同。 */
    List<Map<String, FieldValue>> describe(List<Field> fields, List<JsonNode> values) {
        Map<FieldType, Set<Long>> ids = new EnumMap<>(FieldType.class);
        for (Field f : fields) {
            if (f.stored() && f.dataType().reference()) {
                values.stream().filter(v -> v.has(f.key()))
                        .forEach(v -> ids.computeIfAbsent(f.dataType(), t -> new TreeSet<>()).add(v.get(f.key()).asLong()));
            }
        }
        Map<FieldType, Map<Long, String>> labels = new HashMap<>();
        ids.forEach((type, set) -> labels.put(type, mapper.findReferences(type, set).stream()
                .collect(Collectors.toMap(Reference::id, Reference::label))));
        return values.stream().map(v -> {
            Map<String, FieldValue> result = new LinkedHashMap<>();
            for (Field f : fields) {
                if (f.stored() && v.has(f.key())) {
                    String text = v.get(f.key()).asString();
                    result.put(f.key(), new FieldValue(text,
                            f.dataType().reference() ? labels.get(f.dataType()).get(Long.valueOf(text)) : text));
                }
            }
            return result;
        }).toList();
    }

    /** 以屬性名稱表示內容，供稽核使用。 */
    Map<String, String> snapshot(FormConfig config, JsonNode values) {
        Map<String, FieldValue> described = describe(config.fields(), List.of(values)).get(0);
        Map<String, String> result = new LinkedHashMap<>();
        config.fields().stream().filter(f -> described.containsKey(f.key())).forEach(f -> {
            FieldValue v = described.get(f.key());
            result.put(f.label(), v.text() == null ? v.value() : v.text());
        });
        return result;
    }
}
