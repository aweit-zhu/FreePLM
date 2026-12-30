package com.freeplm.audit;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 寫入稽核紀錄。必須在業務交易內呼叫，業務異動回復時紀錄也一併回復。 */
@Service
public class AuditService {

    /** 被異動的對象；id 可為空，例如以不存在的帳號登入。 */
    public record Target(AuditSubject type, Long id, String label) {
    }

    private final AuditMapper mapper;
    private final JsonMapper json;

    AuditService(AuditMapper mapper, JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Long actorId, AuditAction action, Target target, Map<String, ?> before, Map<String, ?> after,
            String reason) {
        mapper.insert(actorId, action, target, toJson(target.type(), before), toJson(target.type(), after), reason);
    }

    /** 整批寫入同一種資料的建立紀錄。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCreated(long actorId, AuditSubject type, Map<Target, Map<String, ?>> created) {
        mapper.insertAll(actorId, AuditAction.CREATE, type, json.valueToTree(created.entrySet().stream()
                .map(e -> Map.of("id", e.getKey().id(), "label", e.getKey().label(), "after", toJson(type, e.getValue()))).toList()));
    }

    public void record(Long actorId, AuditAction action, Target target) {
        record(actorId, action, target, null, null, null);
    }

    /** 只記錄有變動的欄位；完全沒有變動時不寫入。 */
    public void recordUpdate(Long actorId, Target target, Map<String, ?> before, Map<String, ?> after) {
        recordChange(actorId, AuditAction.UPDATE, target, before, after, null);
    }

    /** 與 {@link #recordUpdate} 相同，但可指定動作與原因。 */
    public void recordChange(Long actorId, AuditAction action, Target target, Map<String, ?> before,
            Map<String, ?> after, String reason) {
        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();
        after.forEach((field, value) -> {
            if (!Objects.equals(before.get(field), value)) {
                oldValues.put(field, before.get(field));
                newValues.put(field, value);
            }
        });
        if (!newValues.isEmpty()) {
            record(actorId, action, target, oldValues, newValues, reason);
        }
    }

    private JsonNode toJson(AuditSubject type, Map<String, ?> values) {
        if (values == null) {
            return null;
        }
        Map<String, Object> allowed = new LinkedHashMap<>();
        values.forEach((field, value) -> {
            if (type.allows(field)) {
                allowed.put(field, value);
            }
        });
        return json.valueToTree(allowed);
    }
}
