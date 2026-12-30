package com.freeplm.approval;

import com.freeplm.form.FormReader.FormInfo;

/** 供 {@link FinalConfirmation} 的實作在有人確認後推進簽核。呼叫前須先鎖定單據。 */
public interface ApprovalProgress {

    /** 目前簽核輪次；不在簽核中時為 null。 */
    Integer openRound(long formId);

    /** 目前的申請人，以及移交前實際送簽的人；不能處理自己的單據。 */
    boolean isApplicant(FormInfo form, long userId);

    /** 重新判斷是否所有確認都已完成，完成時核准單據。 */
    void confirmed(long formId, long actorId);

    void returnToApplicant(long formId, long actorId, String reason);
}
