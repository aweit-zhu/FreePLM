package com.freeplm.search;

import com.freeplm.common.NoNullElements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 進階搜尋的條件。formTypeId 只用於單據，指定後才能使用該類型的屬性。
 *
 * @param columns 除了編號與名稱以外，另外顯示的欄位
 * @param sort    排序的欄位，省略時依編號
 */
record AdvancedQuery(@NotNull SearchKind type, Long formTypeId, @NotNull Match match,
        @NotNull @Size(max = 20) @NoNullElements @Valid List<Rule> rules, boolean includeOld,
        @Size(max = 10) @NoNullElements List<String> columns, @Size(max = 60) String sort, boolean descending) {

    enum Match {
        ALL, ANY
    }

    /** OLDER 為超過 N 天前，WITHIN 為最近 N 天內。 */
    enum Operator {
        CONTAINS, NOT_CONTAINS, EQ, NE, GT, GE, LT, LE, OLDER, WITHIN, EMPTY, NOT_EMPTY;

        boolean needsValue() {
            return this != EMPTY && this != NOT_EMPTY;
        }
    }

    /** 人員欄位的 value 可以是 {@link #ME}，查詢時代入目前的使用者。 */
    record Rule(@NotBlank @Size(max = 60) String field, @NotNull Operator operator, @Size(max = 200) String value) {
    }

    static final String ME = "ME";

    AdvancedQuery {
        columns = columns == null ? List.of() : columns;
    }
}
