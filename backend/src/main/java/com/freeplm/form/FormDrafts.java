package com.freeplm.form;

import com.freeplm.access.CurrentUser;
import com.freeplm.lifecycle.TeamSubject;
import java.util.Map;

/** 供其他模組代使用者建立單據，檢查與畫面建立時相同。 */
public interface FormDrafts {

    /** attributes 以屬性代碼為鍵。回傳單據編號（id）。 */
    long create(String typeCode, String title, TeamSubject team, Map<String, String> attributes, CurrentUser me);

    /** 無法建立這種單據的原因，可以建立時為 null。 */
    String denied(String typeCode, CurrentUser me);

    /** 可以建立時為單據類型的 id，否則為 null。 */
    Long creatable(String typeCode, CurrentUser me);
}
