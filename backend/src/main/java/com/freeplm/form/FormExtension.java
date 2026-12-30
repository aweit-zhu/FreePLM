package com.freeplm.form;

import com.freeplm.common.ApiException.FieldError;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** 內建單據的專屬資料，由負責的模組實作。寫入都在單據的交易內，且單據已鎖定。 */
public interface FormExtension {

    boolean supports(String typeCode);

    /** 內建欄位的內容，以屬性代碼為鍵，格式與 form.attributes 相同；沒有填寫的不列出。 */
    JsonNode values(long formId);

    /** 建立或修改單據時儲存內建欄位。 */
    void save(long formId, JsonNode values);

    /** 送簽前對專屬資料的檢查，與必填屬性一起列出。 */
    List<FieldError> findSubmitProblems(long formId);

    /** 狀態切換時處理專屬資料，丟出例外時整個操作不成立。actorId 為空代表由系統觸發。 */
    void onTransition(long formId, FormEvent event, Long actorId);

    /** 單據進入完成或終止狀態時處理專屬資料，在 {@link #onTransition} 之後執行。丟出例外時整個操作不成立。 */
    default void onClosed(long formId, StateCategory category, Long actorId) {
        // 大多數單據不需要處理
    }

    /** 目前的狀態不能執行這個事件時，專屬資料造成的原因；沒有時為 null，使用一般說明。 */
    default String blockedReason(long formId, FormEvent event) {
        return null;
    }

    /** 由團隊角色決定誰能建立的單據，是否可以移交給這位人員。 */
    default boolean allowsOwner(long formId, long userId) {
        return false;
    }
}
