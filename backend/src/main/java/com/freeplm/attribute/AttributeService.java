package com.freeplm.attribute;

import com.freeplm.attribute.AttributeMapper.Attribute;
import com.freeplm.attribute.AttributeMapper.CategoryRow;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 自訂屬性的定義，以及各版次所存內容的檢查。內容以屬性 id 為鍵。 */
@Service
public class AttributeService {

    /** 畫面使用的欄位。editable 為 false 代表已停用或不再適用，只供查看既有內容。 */
    public record AttributeField(long id, String label, AttributeType dataType, List<String> options, boolean required,
            boolean editable) {
    }

    /** 一筆內容的修改。prefix 加在錯誤的欄位名稱之前；submitted 為 null 時不修改。 */
    public record AttributeChange(String prefix, Map<Long, String> submitted, JsonNode current) {
    }

    record CategoryRef(long id, String code, String name) {
    }

    record AttributeView(long id, AttributeTarget target, String label, AttributeType dataType, List<String> options,
            boolean required, boolean active, List<CategoryRef> categories, boolean inUse, int version) {
    }

    record AttributeInput(String label, AttributeType dataType, List<String> options, boolean required,
            Set<Long> categoryIds) {
    }

    private static final int MAX_TEXT = 1000;
    private static final int MAX_DIGITS = 15;

    private final AttributeMapper mapper;
    private final Map<AttributeTarget, AttributeUsage> usages;
    private final TransactionLock locks;
    private final AuditService audit;
    private final JsonMapper json;

    AttributeService(AttributeMapper mapper, List<AttributeUsage> usages, TransactionLock locks, AuditService audit,
            JsonMapper json) {
        this.mapper = mapper;
        this.usages = usages.stream().collect(Collectors.toMap(AttributeUsage::target, Function.identity()));
        this.locks = locks;
        this.audit = audit;
        this.json = json;
    }

    // ---- 定義 ----

    @Transactional(readOnly = true)
    public List<AttributeView> definitions(AttributeTarget target) {
        Map<Long, List<CategoryRef>> categories = mapper.findCategories(target).stream()
                .collect(Collectors.groupingBy(CategoryRow::attributeId,
                        Collectors.mapping(c -> new CategoryRef(c.id(), c.code(), c.name()), Collectors.toList())));
        AttributeUsage usage = usages.get(target);
        Set<Long> used = usage == null ? Set.of() : Set.copyOf(usage.usedAttributes());
        return mapper.findByTarget(target).stream()
                .map(a -> new AttributeView(a.id(), a.target(), a.label(), a.dataType(), a.optionList(), a.required(),
                        a.active(), categories.getOrDefault(a.id(), List.of()), used.contains(a.id()), a.version()))
                .toList();
    }

    @Transactional
    public AttributeView create(AttributeTarget target, AttributeInput input, long actorId) {
        locks.exclusive(Scope.ATTRIBUTE);
        String label = input.label().strip();
        requireFreeLabel(target, label, null);
        List<String> options = options(input);
        long id = mapper.insert(target, label, input.dataType(), json.valueToTree(options), input.required(), actorId);
        saveCategories(id, target, input.categoryIds());
        AttributeView created = view(target, id);
        audit.record(actorId, AuditAction.CREATE, auditTarget(created), null, snapshot(created), null);
        return created;
    }

    @Transactional
    public AttributeView update(long id, AttributeInput input, boolean active, int version, long actorId) {
        locks.exclusive(Scope.ATTRIBUTE);
        Attribute current = require(id);
        AttributeView before = view(current.target(), id);
        String label = input.label().strip();
        requireFreeLabel(current.target(), label, id);
        List<String> options = options(input);
        if (before.inUse()) {
            requireCompatible(before, input.dataType(), options);
        }
        OptimisticLock.check(mapper.update(id, label, input.dataType(), json.valueToTree(options), input.required(),
                active, version, actorId));
        mapper.deleteCategories(id);
        saveCategories(id, current.target(), input.categoryIds());
        AttributeView after = view(current.target(), id);
        audit.recordUpdate(actorId, auditTarget(after), snapshot(before), snapshot(after));
        return after;
    }

    @Transactional
    public void delete(long id, int version, long actorId) {
        locks.exclusive(Scope.ATTRIBUTE);
        AttributeView before = view(require(id).target(), id);
        if (before.inUse()) {
            throw ApiException.conflict("attribute_in_use", "「" + before.label() + "」已有資料使用，不能刪除，可以改為停用");
        }
        OptimisticLock.check(mapper.delete(id, version));
        audit.record(actorId, AuditAction.DELETE, auditTarget(before), snapshot(before), null, null);
    }

    /** ids 須包含該對象的全部屬性。 */
    @Transactional
    public List<AttributeView> reorder(AttributeTarget target, List<Long> ids, long actorId) {
        locks.exclusive(Scope.ATTRIBUTE);
        Map<Long, String> labels = mapper.findByTarget(target).stream()
                .collect(Collectors.toMap(Attribute::id, Attribute::label, (a, b) -> a, LinkedHashMap::new));
        if (ids.size() != labels.size() || !labels.keySet().equals(new HashSet<>(ids))) {
            throw ApiException.conflict("stale_version", "屬性清單已被其他人修改，請重新載入後再試");
        }
        for (int i = 0; i < ids.size(); i++) {
            mapper.updateOrder(ids.get(i), i + 1);
        }
        audit.recordUpdate(actorId, new AuditService.Target(AuditSubject.CUSTOM_ATTRIBUTE, null, target.label() + "屬性順序"),
                Map.of("order", List.copyOf(labels.values())), Map.of("order", ids.stream().map(labels::get).toList()));
        return definitions(target);
    }

    private void requireCompatible(AttributeView before, AttributeType type, List<String> options) {
        if (before.dataType() != type) {
            throw ApiException.invalid("dataType", "attribute_in_use", "已有資料使用，不能變更類型");
        }
        if (type == AttributeType.SELECT && !options.containsAll(before.options())) {
            List<String> lost = usages.get(before.target()).usedValues(before.id()).stream()
                    .filter(v -> !options.contains(v)).toList();
            if (!lost.isEmpty()) {
                throw ApiException.invalid("options", "option_in_use", "使用中的選項不能移除：" + String.join("、", lost));
            }
        }
    }

    private void requireFreeLabel(AttributeTarget target, String label, Long exceptId) {
        if (target.hasBuiltin(label) || mapper.labelTaken(target, label, exceptId)) {
            throw ApiException.invalid("label", "duplicate_label", target.label() + "已有名稱為「" + label + "」的屬性");
        }
    }

    private static List<String> options(AttributeInput input) {
        if (input.dataType() != AttributeType.SELECT) {
            return List.of();
        }
        List<String> options = input.options() == null ? List.of()
                : input.options().stream().map(String::strip).filter(o -> !o.isEmpty()).distinct().toList();
        if (options.isEmpty()) {
            throw ApiException.invalid("options", "options_required", "選單至少需要一個選項");
        }
        return options;
    }

    private void saveCategories(long id, AttributeTarget target, Set<Long> categoryIds) {
        if (categoryIds == null || categoryIds.isEmpty()) {
            return;
        }
        if (target != AttributeTarget.PART) {
            throw ApiException.invalid("categoryIds", "category_not_allowed", "只有零件屬性可以限定適用分類");
        }
        if (mapper.insertCategories(id, categoryIds) != categoryIds.size()) {
            throw ApiException.invalid("categoryIds", "category_not_found", "選擇的分類不存在");
        }
    }

    private Attribute require(long id) {
        Attribute a = mapper.find(id);
        if (a == null) {
            throw ApiException.notFound("屬性");
        }
        return a;
    }

    private AttributeView view(AttributeTarget target, long id) {
        return definitions(target).stream().filter(a -> a.id() == id).findFirst().orElseThrow();
    }

    private static Map<String, Object> snapshot(AttributeView a) {
        return Map.of("target", a.target().label(), "name", a.label(), "dataType", a.dataType().label(), "options",
                a.options(), "required", a.required(), "active", a.active(), "categories",
                a.categories().stream().map(CategoryRef::code).toList());
    }

    private static AuditService.Target auditTarget(AttributeView a) {
        return new AuditService.Target(AuditSubject.CUSTOM_ATTRIBUTE, a.id(), a.target().label() + "：" + a.label());
    }

    // ---- 內容 ----

    /** 編輯與顯示所需的欄位：適用的屬性，加上 values 中仍有內容的其他屬性。 */
    public List<AttributeField> fields(AttributeTarget target, Long categoryId, Collection<JsonNode> values) {
        Set<Long> applicable = mapper.findApplicable(target, categoryId).stream().map(Attribute::id)
                .collect(Collectors.toSet());
        return mapper.findByTarget(target).stream()
                .filter(a -> applicable.contains(a.id()) || values.stream().anyMatch(v -> v.has(key(a))))
                .map(a -> new AttributeField(a.id(), a.label(), a.dataType(), a.optionList(), a.required(),
                        applicable.contains(a.id())))
                .toList();
    }

    /**
     * 檢查使用者填寫的內容並併入 current。已停用或不適用的屬性不能填寫，但保留既有內容。
     *
     * @param submitted 以屬性 id 為鍵，空白代表清除；為 null 時不修改
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode merge(AttributeTarget target, Long categoryId, Map<Long, String> submitted, JsonNode current) {
        List<FieldError> errors = new ArrayList<>();
        JsonNode result = merge(target, categoryId, List.of(new AttributeChange("", submitted, current)), errors).get(0);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "invalid_attribute", errors.get(0).message(), errors);
        }
        return result;
    }

    /** 與單筆的 merge 相同，用於 BOM 的各個子零件；錯誤加入 errors，由呼叫者決定如何處理。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<JsonNode> merge(AttributeTarget target, Long categoryId, List<AttributeChange> changes,
            List<FieldError> errors) {
        locks.shared(Scope.ATTRIBUTE);
        Map<Long, Attribute> applicable = mapper.findApplicable(target, categoryId).stream()
                .collect(Collectors.toMap(Attribute::id, Function.identity()));
        return changes.stream().map(c -> merge(applicable, c, errors)).toList();
    }

    private static JsonNode merge(Map<Long, Attribute> applicable, AttributeChange change, List<FieldError> errors) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        change.current().propertyStream().forEach(e -> result.set(e.getKey(), e.getValue()));
        if (change.submitted() == null) {
            return result;
        }
        change.submitted().forEach((id, text) -> {
            Attribute a = applicable.get(id);
            String field = change.prefix() + "attributes." + id;
            if (a == null) {
                errors.add(new FieldError(field, "attribute_not_applicable", "這個屬性不存在、已停用或不適用於此分類"));
            } else if (text == null || text.isBlank()) {
                result.remove(key(a));
            } else {
                String problem = put(result, a, text.strip());
                if (problem != null) {
                    errors.add(new FieldError(field, "invalid_attribute", a.label() + problem));
                }
            }
        });
        return result;
    }

    /** 送簽時檢查：啟用、適用且必填，但沒有內容的屬性名稱。 */
    public List<String> missingRequired(AttributeTarget target, Long categoryId, JsonNode values) {
        return mapper.findApplicable(target, categoryId).stream().filter(a -> a.required() && !values.has(key(a)))
                .map(Attribute::label).toList();
    }

    /** 以屬性名稱表示內容，供稽核與比較使用。 */
    public Map<String, String> describe(AttributeTarget target, JsonNode values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Attribute a : mapper.findByTarget(target)) {
            if (values.has(key(a))) {
                result.put(a.label(), values.get(key(a)).asString());
            }
        }
        return result;
    }

    /** 寫入一個內容，格式不正確時回傳說明。 */
    private static String put(ObjectNode result, Attribute a, String text) {
        switch (a.dataType()) {
            case TEXT -> {
                if (text.length() > MAX_TEXT) {
                    return "最多 " + MAX_TEXT + " 個字";
                }
                result.put(key(a), text);
            }
            case SELECT -> {
                if (!a.optionList().contains(text)) {
                    return "沒有「" + text + "」這個選項";
                }
                result.put(key(a), text);
            }
            case DATE -> {
                try {
                    result.put(key(a), LocalDate.parse(text).toString());
                } catch (DateTimeParseException e) {
                    return "須為日期，例如 2027-01-31";
                }
            }
            case NUMBER -> {
                BigDecimal number = number(text);
                if (number == null) {
                    return "須為 " + MAX_DIGITS + " 位數以內的數字";
                }
                result.put(key(a), number);
            }
        }
        return null;
    }

    private static BigDecimal number(String text) {
        try {
            BigDecimal n = new BigDecimal(text).stripTrailingZeros();
            if (n.precision() > MAX_DIGITS || n.scale() > MAX_DIGITS || n.scale() < -MAX_DIGITS) {
                return null;
            }
            return n.scale() < 0 ? n.setScale(0) : n;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String key(Attribute a) {
        return Long.toString(a.id());
    }
}
