package com.freeplm.bom;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 計算位號的數量，例如「C1, C2, R1-R3」為 5 個。 */
final class ReferenceDesignators {

    private static final Pattern DASH = Pattern.compile("\\s*[-~－～–]\\s*");
    private static final Pattern SEPARATOR = Pattern.compile("[\\s,，、;；]+");
    private static final Pattern RANGE = Pattern.compile("(\\D*)(\\d{1,6})-(\\D*)(\\d{1,6})");

    private ReferenceDesignators() {
    }

    static int count(String text) {
        int count = 0;
        for (String token : SEPARATOR.split(DASH.matcher(text.strip()).replaceAll("-"))) {
            count += token.isEmpty() ? 0 : size(token);
        }
        return count;
    }

    /** 結尾可省略代號（R1-3）；代號不同或順序相反時視為一個位號。 */
    private static int size(String token) {
        Matcher m = RANGE.matcher(token);
        if (!m.matches() || !(m.group(3).isEmpty() || m.group(3).equalsIgnoreCase(m.group(1)))) {
            return 1;
        }
        int length = Integer.parseInt(m.group(4)) - Integer.parseInt(m.group(2)) + 1;
        return Math.max(length, 1);
    }
}
