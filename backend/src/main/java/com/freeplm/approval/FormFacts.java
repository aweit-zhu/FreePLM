package com.freeplm.approval;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** 由具有受影響項目的單據模組提供，供關卡條件判斷與傳送給程式。 */
public interface FormFacts {

    /** 可用於條件的特性，例如「含外購零件」。 */
    record Fact(String key, String label) {
    }

    boolean supports(String typeCode);

    List<Fact> facts(String typeCode);

    boolean test(long formId, String key);

    /** 傳送給程式的受影響項目。 */
    List<JsonNode> items(long formId);
}
