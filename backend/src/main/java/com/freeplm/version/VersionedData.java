package com.freeplm.version;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditService;
import com.freeplm.common.ApiException.FieldError;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** 由零件、BOM 等模組實作，提供版本控管所需的讀寫。內容以 JSON 表示，格式由各模組決定。 */
public interface VersionedData {

    /** 一個版次。number 為料號或文件編號；productIds 為適用產品，空集合代表共用。 */
    record Head(long revisionId, long subjectId, String number, String rev, int iterationNo, String status,
            Set<Long> productIds) {

        public String label() {
            return "RELEASED".equals(status) ? rev : rev + "." + iterationNo;
        }
    }

    /** 以名稱表示的內容，供比對使用。items 為清單類的內容，例如 BOM 明細，以 key 對應前後。 */
    record Description(Map<String, String> fields, List<Item> items) {
    }

    record Item(String key, String label, Map<String, String> fields) {
    }

    VersionKind kind();

    Permission permission();

    /** 取得入庫檢查需要的交易鎖。須在鎖定任何資料列之前呼叫，避免互相等待。 */
    void lockForCheckin();

    /** 版次不存在時回傳 null。lock 為 true 時鎖定到交易結束。 */
    Head find(long revisionId, boolean lock);

    /** 最後一次入庫的內容。 */
    JsonNode read(long revisionId);

    /** 將工作副本中不屬於版次的部分更新為目前的主檔內容。 */
    default JsonNode refresh(long revisionId, JsonNode working) {
        return working;
    }

    /** 以最新資料完整檢查後寫入正式表，並將小版本加 1。 */
    void apply(Head head, JsonNode content, CurrentUser me);

    /** 複製 fromRevisionId 的完整內容，建立在庫的草稿版次。 */
    long insertNext(long fromRevisionId, String rev, int revSeq, long actorId);

    /** 送簽與發行時對內容的檢查。checkRequired 為 false 時不檢查必填的自訂屬性。 */
    List<FieldError> findSubmitProblems(long revisionId, boolean checkRequired);

    Description describe(JsonNode content);

    AuditService.Target auditTarget(Head head);

    /** 稽核紀錄使用的目前內容。 */
    Map<String, Object> auditValues(Head head);
}
