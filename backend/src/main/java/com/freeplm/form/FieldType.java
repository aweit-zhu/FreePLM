package com.freeplm.form;

public enum FieldType {
    TEXT("文字"), LONG_TEXT("長文字"), NUMBER("數字"), DATE("日期"), SELECT("選單"), PERSON("人員"), PART("零件"),
    BOM("BOM"), DOCUMENT("文件"), PRODUCT("產品"), PROJECT("專案"), FORM("單據"), ATTACHMENT("附件"),
    /** 內建單據的專屬內容，存於各自的資料表，不能自行新增。 */
    CORE("專屬內容");

    private final String label;

    FieldType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 內容為其他資料的 id。 */
    boolean reference() {
        return switch (this) {
            case PERSON, PART, BOM, DOCUMENT, PRODUCT, PROJECT, FORM -> true;
            default -> false;
        };
    }
}
