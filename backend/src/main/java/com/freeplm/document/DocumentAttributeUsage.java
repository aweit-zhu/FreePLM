package com.freeplm.document;

import com.freeplm.attribute.AttributeTarget;
import com.freeplm.attribute.AttributeUsage;
import java.util.List;
import org.springframework.stereotype.Component;

/** 文件的自訂屬性內容。 */
@Component
class DocumentAttributeUsage implements AttributeUsage {

    private final DocumentMapper mapper;

    DocumentAttributeUsage(DocumentMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AttributeTarget target() {
        return AttributeTarget.DOCUMENT;
    }

    @Override
    public List<String> usedValues(long attributeId) {
        return mapper.findAttributeValues(Long.toString(attributeId));
    }

    @Override
    public List<Long> usedAttributes() {
        return mapper.findUsedAttributes();
    }
}
