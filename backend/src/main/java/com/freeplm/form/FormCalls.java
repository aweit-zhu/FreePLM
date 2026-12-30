package com.freeplm.form;

import com.freeplm.form.FormConfig.ActionEvent;

/** 單據狀態改變後要呼叫的外部程式。 */
public interface FormCalls {

    /** 與狀態變更在同一交易排入，提交後才由背景送出，因此呼叫失敗不影響單據。 */
    void enqueue(long endpointId, long formId, ActionEvent event);
}
