package com.freeplm.common;

/** 樂觀鎖：UPDATE 以 version 為條件，沒有更新到資料列即代表已被他人修改。 */
public final class OptimisticLock {

    private OptimisticLock() {
    }

    public static void check(int updatedRows) {
        if (updatedRows != 1) {
            throw ApiException.conflict("stale_version", "資料已被其他人修改，請重新載入後再試");
        }
    }
}
