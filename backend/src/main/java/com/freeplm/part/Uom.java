package com.freeplm.part;

import com.freeplm.common.ApiException;
import java.math.BigDecimal;

/** 計量單位。 */
public record Uom(long id, String code, String name, int decimalPlaces, boolean active, boolean inUse, int version) {

    /** 用量須符合單位的小數位數；尾端的 0 不計。 */
    public void requireQuantity(String field, BigDecimal quantity) {
        if (quantity.stripTrailingZeros().scale() > decimalPlaces) {
            throw ApiException.invalid(field, "uom_precision",
                    code + (decimalPlaces == 0 ? " 只接受整數" : " 最多 " + decimalPlaces + " 位小數"));
        }
    }
}
