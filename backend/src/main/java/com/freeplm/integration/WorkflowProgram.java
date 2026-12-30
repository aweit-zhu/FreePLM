package com.freeplm.integration;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 程式關卡可選用的內建程式，實作並註冊為 bean 即可。由背景工作在交易外執行；
 * 丟出例外時會重試，因此執行內容必須可以重複執行。
 */
public interface WorkflowProgram {

    /** payload 與傳送給外部程式的內容相同。 */
    record ProgramRequest(UUID callId, long formId, JsonNode payload) {
    }

    /** message 為顯示在簽核歷程的說明，可為 null。 */
    record ProgramResponse(ProgramResult result, String message, Map<String, ?> outputs) {
    }

    String code();

    String label();

    /** 顯示在流程設定頁的用途與適用單據。 */
    default String description() {
        return "";
    }

    default List<ProgramOutput> outputs() {
        return List.of();
    }

    ProgramResponse run(ProgramRequest request);
}
