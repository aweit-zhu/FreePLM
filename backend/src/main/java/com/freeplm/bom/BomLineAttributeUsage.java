package com.freeplm.bom;

import com.freeplm.attribute.AttributeTarget;
import com.freeplm.attribute.AttributeUsage;
import java.util.List;
import org.springframework.stereotype.Component;

/** BOM 每個子零件的自訂屬性內容。 */
@Component
class BomLineAttributeUsage implements AttributeUsage {

    private final BomMapper mapper;

    BomLineAttributeUsage(BomMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public AttributeTarget target() {
        return AttributeTarget.BOM_LINE;
    }

    @Override
    public List<String> usedValues(long attributeId) {
        return mapper.findLineAttributeValues(Long.toString(attributeId));
    }

    @Override
    public List<Long> usedAttributes() {
        return mapper.findUsedLineAttributes();
    }
}
