package com.freeplm.search;

/** 可以搜尋的資料種類，名稱與 search_index.object_type 相同。 */
public enum SearchKind {
    PRODUCT("產品"), PROJECT("專案"), PART("零件"), BOM("BOM"), DOCUMENT("文件"), FORM("單據"), SUPPLIER("廠商");

    private final String label;

    SearchKind(String label) {
        this.label = label;
    }

    String label() {
        return label;
    }
}
