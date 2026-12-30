package com.freeplm.form;

import com.freeplm.common.ApiException.FieldError;
import java.util.List;

/** 單據架構需要由簽核模組確認的事項。 */
public interface FormApprovals {

    /** 發布單據類型前的檢查：必須已有簽核流程，且流程的條件適用於新設定。 */
    List<FieldError> checkPublish(long typeId, String typeCode, FormConfig config);

    /** 新申請人在這張單據尚有待簽任務時不能移交。 */
    void checkTransfer(long formId, long newOwnerId);
}
