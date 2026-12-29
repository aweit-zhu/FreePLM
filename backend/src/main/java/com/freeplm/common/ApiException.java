package com.freeplm.common;

import java.util.List;
import org.springframework.http.HttpStatus;

/** 可預期的業務錯誤，由 {@link ApiExceptionHandler} 轉為 Problem Details。 */
public class ApiException extends RuntimeException {

    /** 單一欄位或項目的錯誤。field 為空時表示整體錯誤。 */
    public record FieldError(String field, String code, String message) {
    }

    private final HttpStatus status;
    private final String code;
    private final transient List<FieldError> errors;

    public ApiException(HttpStatus status, String code, String message, List<FieldError> errors) {
        super(message);
        this.status = status;
        this.code = code;
        this.errors = List.copyOf(errors);
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", "找不到" + what, List.of());
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message, List.of());
    }

    public static ApiException forbidden(String code, String message) {
        return new ApiException(HttpStatus.FORBIDDEN, code, message, List.of());
    }

    /** 資料內容不符合規則，並指出欄位。 */
    public static ApiException invalid(String field, String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message,
                List.of(new FieldError(field, code, message)));
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldError> errors() {
        return errors;
    }
}
