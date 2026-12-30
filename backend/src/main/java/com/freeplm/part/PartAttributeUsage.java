package com.freeplm.part;

import com.freeplm.attribute.AttributeTarget;
import com.freeplm.attribute.AttributeUsage;
import java.util.List;
import org.springframework.stereotype.Component;

/** 零件的自訂屬性內容，包含小版本與尚未入庫的修改。 */
@Component
class PartAttributeUsage implements AttributeUsage {

    private final PartMapper mapper;

    PartAttributeUsage(PartMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AttributeTarget target() {
        return AttributeTarget.PART;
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
