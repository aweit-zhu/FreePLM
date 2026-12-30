package com.freeplm.form;

import java.util.Map;

/**
 * 內建動作。各模組實作並註冊為 bean，管理員只能從已註冊的動作選用。
 * 與狀態變更在同一交易執行，丟出例外時整個操作不成立。
 */
public interface FormActionHandler {

    /** settings 為設定中的參數。actorId 為空代表由系統觸發。 */
    record FormContext(long formId, String typeCode, long ownerId, Long actorId, Map<String, Object> settings) {
    }

    /** 設定中使用的代碼，不可重複。 */
    String code();

    String label();

    /** 是否可用於這種單據。 */
    default boolean supports(String typeCode) {
        return true;
    }

    void run(FormContext context);
}
