package com.freeplm.common;

import java.util.Locale;

/** 使用者輸入文字的整理。 */
public final class Texts {

    private Texts() {
    }

    public static String orEmpty(String s) {
        return s == null ? "" : s.strip();
    }

    public static String orNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** 不分大小寫的代碼一律以大寫儲存。 */
    public static String code(String s) {
        return s.strip().toUpperCase(Locale.ROOT);
    }
}
