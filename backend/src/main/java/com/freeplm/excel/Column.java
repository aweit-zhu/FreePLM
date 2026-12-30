package com.freeplm.excel;

import java.util.List;

/** 匯入檔的一個欄位。choices 為可以填寫的內容，沒有限制時為空。 */
public record Column(String key, String label, boolean required, String help, String example, List<String> choices) {

    public static Column of(String key, String label, boolean required, String help, String example, String... choices) {
        return new Column(key, label, required, help, example, List.of(choices));
    }

    String header() {
        return required ? label + "*" : label;
    }
}
