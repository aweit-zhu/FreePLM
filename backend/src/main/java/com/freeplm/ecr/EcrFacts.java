package com.freeplm.ecr;

import com.freeplm.approval.FormFacts;
import com.freeplm.ecr.EcrMapper.Item;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** ECR 受影響項目的特性，供簽核流程的條件判斷，並將項目傳送給程式。 */
@Component
class EcrFacts implements FormFacts {

    private static final String BUY = "BUY_PART";
    private static final String MAKE = "MAKE_PART";

    private final EcrMapper mapper;
    private final JsonMapper json;

    EcrFacts(EcrMapper mapper, JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public boolean supports(String typeCode) {
        return EcrExtension.TYPE.equals(typeCode);
    }

    @Override
    public List<Fact> facts(String typeCode) {
        return List.of(new Fact(BUY, "含外購零件"), new Fact(MAKE, "含自製零件"));
    }

    @Override
    public boolean test(long formId, String key) {
        return mapper.hasPartFrom(formId, key.equals(BUY) ? "BUY" : "MAKE");
    }

    @Override
    public List<JsonNode> items(long formId) {
        return mapper.findItems(formId).stream().map(this::toJson).toList();
    }

    private JsonNode toJson(Item i) {
        ObjectNode node = json.createObjectNode();
        node.put("kind", i.kind().name());
        node.put("id", i.subjectId());
        node.put("number", i.number());
        node.put("name", i.name());
        node.put("note", i.note());
        return node;
    }
}
