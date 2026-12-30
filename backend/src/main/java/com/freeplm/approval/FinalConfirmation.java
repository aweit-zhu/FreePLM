package com.freeplm.approval;

import com.freeplm.form.FormReader.FormInfo;

/** 所有關卡通過後、單據核准前的固定步驟，由單據所屬的模組實作，不在可編輯的流程中。 */
public interface FinalConfirmation {

    boolean supports(String typeCode);

    /** 補上這一輪需要的確認。回傳 true 代表仍有人尚未確認，單據暫不核准。 */
    boolean prepare(FormInfo form, int roundNo);

    /** 退回、否決或撤回時，取消尚未完成的確認。 */
    void cancel(long formId);

    /** 這位人員在這張單據是否還有待確認的項目。 */
    boolean hasPending(long formId, long userId);
}
