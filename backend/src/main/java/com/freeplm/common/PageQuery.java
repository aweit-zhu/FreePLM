package com.freeplm.common;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** 分頁參數，page 由 1 開始。 */
public record PageQuery(@Min(1) @Max(1_000_000) Integer page, @Min(1) @Max(100) Integer size) {

    public PageQuery {
        page = page == null ? 1 : page;
        size = size == null ? 20 : size;
    }

    public int offset() {
        return (page - 1) * size;
    }
}
