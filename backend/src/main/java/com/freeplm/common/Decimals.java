package com.freeplm.common;

import java.math.BigDecimal;

/** 使用者輸入的數字。 */
public final class Decimals {

    public static final int MAX_DIGITS = 15;

    private Decimals() {
    }

    /** 格式不正確或超過 {@link #MAX_DIGITS} 位時回傳 null。 */
    public static BigDecimal parse(String text) {
        try {
            BigDecimal n = new BigDecimal(text).stripTrailingZeros();
            if (n.precision() > MAX_DIGITS || n.scale() > MAX_DIGITS || n.scale() < -MAX_DIGITS) {
                return null;
            }
            return n.scale() < 0 ? n.setScale(0) : n;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
