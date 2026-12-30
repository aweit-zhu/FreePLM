package com.freeplm.bom;

import com.freeplm.attribute.AttributeTarget;
import com.freeplm.attribute.AttributeUsage;
import java.util.List;
import org.springframework.stereotype.Component;

/** 整份 BOM 的自訂屬性內容。 */
@Component
class BomAttributeUsage implements AttributeUsage {

    private final BomMapper mapper;

    BomAttributeUsage(BomMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AttributeTarget target() {
        return AttributeTarget.BOM;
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
