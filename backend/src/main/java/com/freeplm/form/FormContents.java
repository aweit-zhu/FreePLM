package com.freeplm.form;

import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormMapper.FormRow;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 合併 form.attributes 與內建單據專屬資料表中的欄位，讓兩者以相同方式檢查與顯示。 */
@Component
class FormContents {

    private final List<FormExtension> extensions;

    FormContents(List<FormExtension> extensions) {
        this.extensions = extensions;
    }

    /** 一種單據的專屬資料可以由多個模組負責，例如 ECN 的受影響項目與來源 ECR。 */
    List<FormExtension> extensions(String typeCode) {
        return extensions.stream().filter(e -> e.supports(typeCode)).toList();
    }

    JsonNode read(FormRow form) {
        ObjectNode all = copy(form.attributes());
        extensions(form.typeCode()).forEach(e -> e.values(form.id()).propertyStream().forEach(v -> all.set(v.getKey(), v.getValue())));
        return all;
    }

    /** 存於 form.attributes 的部分。 */
    static ObjectNode stored(FormConfig config, ObjectNode all) {
        return select(config, all, true);
    }

    void saveLocked(long formId, String typeCode, FormConfig config, ObjectNode all) {
        extensions(typeCode).forEach(e -> e.save(formId, select(config, all, false)));
    }

    /** 已從設定移除的屬性仍保留在 form.attributes。 */
    private static ObjectNode select(FormConfig config, ObjectNode all, boolean stored) {
        ObjectNode result = copy(all);
        List<String> locked = config.fields().stream().filter(Field::locked).map(Field::key).toList();
        all.propertyNames().stream().filter(k -> locked.contains(k) == stored).forEach(result::remove);
        return result;
    }

    private static ObjectNode copy(JsonNode source) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        source.propertyStream().forEach(e -> result.set(e.getKey(), e.getValue()));
        return result;
    }
}
