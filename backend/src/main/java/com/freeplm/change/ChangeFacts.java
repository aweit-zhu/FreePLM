package com.freeplm.change;

import com.freeplm.approval.FormFacts;
import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.version.VersionKind;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 受影響項目的特性，供簽核流程的條件判斷，並將項目傳送給程式。 */
@Component
class ChangeFacts implements FormFacts {

    private static final String BUY = "BUY_PART";
    private static final String MAKE = "MAKE_PART";

    private final ChangeMapper mapper;
    private final JsonMapper json;

    ChangeFacts(ChangeMapper mapper, JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public boolean supports(String typeCode) {
        return ChangeType.of(typeCode) != null;
    }

    @Override
    public List<Fact> facts(String typeCode) {
        List<Fact> result = new ArrayList<>();
        if (ChangeType.of(typeCode).kinds.contains(VersionKind.PART)) {
            result.add(new Fact(BUY, "含外購零件"));
            result.add(new Fact(MAKE, "含自製零件"));
        }
        for (Action a : Action.values()) {
            result.add(new Fact(a.name(), "含" + a.label + "的項目"));
        }
        return result;
    }

    @Override
    public boolean test(long formId, String key) {
        return switch (key) {
            case BUY -> mapper.hasPartFrom(formId, "BUY");
            case MAKE -> mapper.hasPartFrom(formId, "MAKE");
            default -> mapper.findItems(formId).stream().anyMatch(i -> i.action().name().equals(key));
        };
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
        node.put("action", i.action().name());
        node.put("stockDisposition", i.stockDisposition() == null ? null : i.stockDisposition().name());
        return node;
    }
}
