package com.freeplm.common;

import java.time.LocalDate;
import java.time.ZoneId;

/** 業務日期一律以台北時間判斷。 */
public final class BusinessDate {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");

    private BusinessDate() {
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }
}
