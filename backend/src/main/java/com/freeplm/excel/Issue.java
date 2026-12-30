package com.freeplm.excel;

import com.freeplm.common.ApiException.FieldError;

/** 匯入檔某一列的問題。blocking 為 false 時只是提醒，仍可匯入。 */
public record Issue(int row, String field, String message, boolean blocking) {

    public static Issue error(int row, String field, String message) {
        return new Issue(row, field, message, true);
    }

    public static Issue warning(int row, String field, String message) {
        return new Issue(row, field, message, false);
    }

    FieldError toFieldError() {
        return new FieldError("rows[" + row + "]", "import_error", describe());
    }

    String describe() {
        return "第 " + row + " 列「" + field + "」：" + message;
    }
}
