package com.freeplm.attribute;

import java.util.List;

/** 由保存屬性內容的模組實作，回報某個屬性是否已有內容，包含所有版次與小版本。 */
public interface AttributeUsage {

    AttributeTarget target();

    /** 已填寫的內容，不重複；選單屬性用來判斷選項能否移除。 */
    List<String> usedValues(long attributeId);

    /** 目前已有內容的屬性。 */
    List<Long> usedAttributes();
}
