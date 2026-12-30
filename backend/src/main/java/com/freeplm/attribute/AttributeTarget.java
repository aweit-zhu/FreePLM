package com.freeplm.attribute;

import static com.freeplm.attribute.AttributeType.NUMBER;
import static com.freeplm.attribute.AttributeType.SELECT;
import static com.freeplm.attribute.AttributeType.TEXT;

import java.util.List;

/** 自訂屬性的套用對象，以及各對象不可修改的內建屬性。 */
public enum AttributeTarget {
    PART("零件", field("料號", TEXT, true), field("名稱", TEXT, true), field("規格", TEXT, false),
            field("分類", SELECT, true), field("單位", SELECT, true), field("來源", SELECT, true),
            field("歸屬", SELECT, true), field("適用產品", SELECT, false)),
    BOM("整份 BOM", field("說明", TEXT, false), field("基準數量", NUMBER, true)),
    BOM_LINE("每個子零件", field("項次", NUMBER, true), field("子零件", SELECT, true), field("用量", NUMBER, true),
            field("位號", TEXT, false), field("替代料", SELECT, false), field("備註", TEXT, false)),
    DOCUMENT("文件", field("文件編號", TEXT, true), field("名稱", TEXT, true), field("類型", SELECT, true),
            field("檔案", SELECT, true));

    public record BuiltinField(String label, AttributeType dataType, boolean required) {
    }

    private final String label;
    private final List<BuiltinField> builtin;

    AttributeTarget(String label, BuiltinField... builtin) {
        this.label = label;
        this.builtin = List.of(builtin);
    }

    public String label() {
        return label;
    }

    public List<BuiltinField> builtin() {
        return builtin;
    }

    boolean hasBuiltin(String name) {
        String compact = name.replaceAll("\\s", "");
        return builtin.stream().anyMatch(f -> f.label().equals(compact));
    }

    private static BuiltinField field(String label, AttributeType type, boolean required) {
        return new BuiltinField(label, type, required);
    }
}
