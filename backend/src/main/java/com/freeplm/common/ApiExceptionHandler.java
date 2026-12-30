package com.freeplm.common;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(ApiException e) {
        return ResponseEntity.status(e.status()).body(Problems.of(e.status(), e.code(), e.getMessage(), e.errors()));
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(AccessDeniedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Problems.of(HttpStatus.FORBIDDEN, "forbidden", "沒有執行此操作的權限", List.of()));
    }

    /** 各模組會先檢查重複並回傳明確訊息，這裡處理並行寫入時由資料庫限制擋下的情況。 */
    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(DuplicateKeyException e) {
        log.warn("資料庫唯一限制擋下寫入：{}", e.getMostSpecificCause().getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Problems.of(HttpStatus.CONFLICT, "duplicate", "已有相同的資料，請重新整理後再試", List.of()));
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(Exception e) {
        log.error("未預期的錯誤", e);
        return ResponseEntity.internalServerError()
                .body(Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "系統發生錯誤，請稍後再試", List.of()));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        var errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> new ApiException.FieldError(f.getField(), "invalid", f.getDefaultMessage())).toList();
        return handleExceptionInternal(e, Problems.of(status, "validation_failed", "資料內容不正確", errors), headers, status, request);
    }

    /** 超過上傳上限的請求在進入 controller 之前就會被拒絕。 */
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(e, Problems.of(status, "file_too_large", "檔案過大，單檔上限為 50 MB", List.of()),
                headers, status, request);
    }

    /** 其他由 Spring MVC 產生的錯誤（格式錯誤、方法不支援等）也補上相同欄位。 */
    @Override
    protected ResponseEntity<Object> createResponseEntity(Object body, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        if (body instanceof ProblemDetail p && (p.getProperties() == null || !p.getProperties().containsKey("code"))) {
            p.setProperty("code", status.value() == 404 ? "not_found" : "bad_request");
            p.setProperty("errors", List.of());
        }
        return super.createResponseEntity(body, headers, status, request);
    }
}
