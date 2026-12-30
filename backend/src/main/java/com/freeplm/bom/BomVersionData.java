package com.freeplm.bom;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.bom.BomData.Line;
import com.freeplm.bom.BomData.Substitute;
import com.freeplm.bom.BomMapper.Component;
import com.freeplm.bom.BomMapper.ContentRow;
import com.freeplm.bom.BomMapper.Cycle;
import com.freeplm.bom.BomMapper.HeadRow;
import com.freeplm.bom.BomMapper.SubstituteRow;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.part.PartScopeValidator;
import com.freeplm.part.PartScopeValidator.PartScopeRef;
import com.freeplm.part.Uom;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionedData;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** BOM 的出庫與入庫內容，以及明細的檢查。 */
@Service
class BomVersionData implements VersionedData {

    private final BomMapper mapper;
    private final PartScopeValidator scopes;
    private final AttributeService attributes;
    private final TransactionLock locks;
    private final JsonMapper json;

    BomVersionData(BomMapper mapper, PartScopeValidator scopes, AttributeService attributes, TransactionLock locks,
            JsonMapper json) {
        this.mapper = mapper;
        this.scopes = scopes;
        this.attributes = attributes;
        this.locks = locks;
        this.json = json;
    }

    @Override
    public VersionKind kind() {
        return VersionKind.BOM;
    }

    @Override
    public Permission permission() {
        return Permission.PART_EDIT;
    }

    @Override
    public void lockForCheckin() {
        locks.exclusive(Scope.BOM_STRUCTURE);
    }

    /** BOM 的歸屬與團隊限制依上層零件判斷。 */
    @Override
    public Head find(long revisionId, boolean lock) {
        if (lock) {
            mapper.lockBomOfRevision(revisionId);
        }
        HeadRow r = mapper.findHead(revisionId);
        return r == null ? null : new Head(revisionId, r.bomId(), r.partNumber(), r.rev(), r.iterationNo(), r.status(),
                scopes.find(List.of(r.partId())).get(r.partId()).productIds());
    }

    @Override
    public JsonNode read(long revisionId) {
        return toJson(load(revisionId));
    }

    BomData load(long revisionId) {
        ContentRow c = mapper.findContent(revisionId);
        Map<Long, List<Substitute>> substitutes = mapper.findSubstitutes(revisionId).stream()
                .collect(Collectors.groupingBy(SubstituteRow::lineId,
                        Collectors.mapping(s -> new Substitute(s.partId(), s.quantity()), Collectors.toList())));
        return new BomData(c.description(), c.baseQuantity(), c.attributes(), mapper.findLines(revisionId).stream()
                .map(l -> new Line(l.lineNo(), l.partId(), l.quantity(), l.referenceDesignator(), l.attributes(), l.remark(),
                        substitutes.get(l.id()))).toList());
    }

    @Override
    public void apply(Head head, JsonNode content, CurrentUser me) {
        BomData data = parse(content);
        requireValid(findProblems(head.revisionId(), data));
        OptimisticLock.check(mapper.updateRevision(head.revisionId(), data, me.id()));
        mapper.deleteLines(head.revisionId());
        insertLines(head.revisionId(), data);
    }

    private void insertLines(long revisionId, BomData data) {
        for (Line line : data.lines()) {
            long lineId = mapper.insertLine(revisionId, line);
            for (int i = 0; i < line.substitutes().size(); i++) {
                mapper.insertSubstitute(lineId, i + 1, line.substitutes().get(i));
            }
        }
    }

    @Override
    public long insertNext(long fromRevisionId, String rev, int revSeq, long actorId) {
        long id = mapper.insertNextRevision(fromRevisionId, rev, revSeq, actorId);
        insertLines(id, load(fromRevisionId));
        return id;
    }

    // ---- 檢查 ----

    /** 入庫後子零件的歸屬或結構可能已經改變，因此重新檢查明細。子零件是否已發行或停用由變更單據檢查。 */
    @Override
    public List<FieldError> findSubmitProblems(long revisionId, boolean checkRequired) {
        String prefix = mapper.findHead(revisionId).partNumber() + " 的 BOM";
        BomData data = load(revisionId);
        if (data.lines().isEmpty()) {
            return List.of(new FieldError(null, "bom_empty", prefix + " 至少需要一個子零件"));
        }
        List<FieldError> problems = new ArrayList<>();
        findProblems(revisionId, data).forEach(p -> problems.add(new FieldError(null, p.code(), prefix + "：" + p.message())));
        if (checkRequired) {
            attributes.missingRequired(AttributeTarget.BOM, null, data.attributes()).forEach(label -> problems.add(
                    new FieldError(null, "attribute_required", prefix + " 未填寫「" + label + "」")));
            Map<Long, Component> components = components(data.componentIds());
            data.lines().forEach(l -> attributes.missingRequired(AttributeTarget.BOM_LINE, null, l.attributes())
                    .forEach(label -> problems.add(new FieldError(null, "attribute_required", prefix + " 的子零件 "
                            + components.get(l.partId()).partNumber() + " 未填寫「" + label + "」"))));
        }
        return problems;
    }

    static void requireValid(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, errors.get(0).code(), errors.get(0).message(), errors);
        }
    }

    /**
     * 編輯與入庫共用的檢查，一次列出所有問題。欄位以 lines[順序] 表示。
     * 已入庫的明細後來才停用時不視為新加入，仍可繼續編輯其他內容；發行時再擋下。
     */
    List<FieldError> findProblems(long revisionId, BomData data) {
        List<FieldError> errors = new ArrayList<>();
        long parentId = mapper.findHead(revisionId).partId();
        Set<Long> ids = data.componentIds();
        if (ids.isEmpty()) {
            return errors;
        }
        Checker checker = new Checker(scopes, scopes.find(List.of(parentId)).get(parentId), components(ids),
                scopes.find(ids), load(revisionId).componentIds(), errors);
        Map<Long, Integer> lineOfPart = new HashMap<>();
        Set<Integer> lineNumbers = new HashSet<>();
        for (int i = 0; i < data.lines().size(); i++) {
            Line line = data.lines().get(i);
            String field = "lines[" + i + "].";
            if (!lineNumbers.add(line.lineNo())) {
                errors.add(new FieldError(field + "lineNo", "duplicate_line_no", "項次 " + line.lineNo() + " 重複"));
            }
            Integer existing = lineOfPart.putIfAbsent(line.partId(), line.lineNo());
            if (existing != null) {
                errors.add(new FieldError(field + "partId", "duplicate_component",
                        checker.number(line.partId()) + " 已在項次 " + existing + "，請直接修改用量"));
            }
            checker.check(field, line.partId(), line.quantity());
            Set<Long> substitutes = new HashSet<>();
            for (int j = 0; j < line.substitutes().size(); j++) {
                Substitute s = line.substitutes().get(j);
                String substituteField = field + "substitutes[" + j + "].";
                if (s.partId() == line.partId()) {
                    errors.add(new FieldError(substituteField + "partId", "same_as_main", "替代料不能與主料相同"));
                } else if (!substitutes.add(s.partId())) {
                    errors.add(new FieldError(substituteField + "partId", "duplicate_substitute",
                            checker.number(s.partId()) + " 重複指定為替代料"));
                }
                checker.check(substituteField, s.partId(), s.quantity());
            }
        }
        if (mapper.formsCycle(parentId, ids, BusinessDate.today())) {
            Cycle cycle = mapper.findCycle(parentId, ids, BusinessDate.today());
            errors.add(new FieldError(fieldOf(data, cycle.componentId()), "bom_cycle", "會形成循環：" + cycle.path()));
        }
        return errors;
    }

    /** 對每個主料與替代料相同的檢查。 */
    private record Checker(PartScopeValidator validator, PartScopeRef parent, Map<Long, Component> components,
            Map<Long, PartScopeRef> scopes, Set<Long> existing, List<FieldError> errors) {

        String number(long partId) {
            Component c = components.get(partId);
            return c == null ? "這個零件" : c.partNumber();
        }

        void check(String field, long partId, BigDecimal quantity) {
            Component c = components.get(partId);
            if (c == null) {
                errors.add(new FieldError(field + "partId", "part_not_found", "選擇的零件不存在"));
                return;
            }
            if (c.obsoleteFrom() != null && !existing.contains(partId)) {
                boolean effective = !c.obsoleteFrom().isAfter(BusinessDate.today());
                errors.add(new FieldError(field + "partId", "part_obsolete", c.partNumber()
                        + (effective ? " 已停用" : " 將於 " + c.obsoleteFrom() + " 停用") + "，不能加入 BOM"));
            }
            String scope = validator.problem(parent, scopes.get(partId));
            if (scope != null) {
                errors.add(new FieldError(field + "partId", "scope_mismatch", scope));
            }
            String precision = Uom.precisionProblem(c.uomCode(), c.decimalPlaces(), quantity);
            if (quantity.signum() <= 0) {
                errors.add(new FieldError(field + "quantity", "invalid_quantity", "用量須大於 0"));
            } else if (precision != null) {
                errors.add(new FieldError(field + "quantity", "uom_precision", precision));
            }
        }
    }

    private static String fieldOf(BomData data, long componentId) {
        for (int i = 0; i < data.lines().size(); i++) {
            Line line = data.lines().get(i);
            if (line.partId() == componentId) {
                return "lines[" + i + "].partId";
            }
            for (int j = 0; j < line.substitutes().size(); j++) {
                if (line.substitutes().get(j).partId() == componentId) {
                    return "lines[" + i + "].substitutes[" + j + "].partId";
                }
            }
        }
        return "lines";
    }

    // ---- 比對與稽核 ----

    @Override
    public Description describe(JsonNode content) {
        BomData d = parse(content);
        Map<Long, Component> components = components(d.componentIds());
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("說明", d.description().isEmpty() ? null : d.description());
        fields.put("基準數量", Integer.toString(d.baseQuantity()));
        fields.putAll(attributes.describe(AttributeTarget.BOM, d.attributes()));
        return new Description(fields, d.lines().stream().map(l -> describe(l, components)).toList());
    }

    private Item describe(Line l, Map<Long, Component> components) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("項次", Integer.toString(l.lineNo()));
        fields.put("用量", l.quantity().toPlainString());
        fields.put("位號", l.referenceDesignator().isEmpty() ? null : l.referenceDesignator());
        fields.put("替代料", l.substitutes().isEmpty() ? null : l.substitutes().stream()
                .map(s -> label(components, s.partId(), false) + " × " + s.quantity().toPlainString())
                .collect(Collectors.joining("、")));
        fields.put("備註", l.remark().isEmpty() ? null : l.remark());
        fields.putAll(attributes.describe(AttributeTarget.BOM_LINE, l.attributes()));
        return new Item(Long.toString(l.partId()), label(components, l.partId(), true), fields);
    }

    /** 舊的小版本可能使用已經刪除的零件。 */
    private static String label(Map<Long, Component> components, long partId, boolean withName) {
        Component c = components.get(partId);
        return c == null ? "（已刪除的零件）" : withName ? c.partNumber() + " " + c.name() : c.partNumber();
    }

    @Override
    public AuditService.Target auditTarget(Head head) {
        return new AuditService.Target(AuditSubject.BOM, head.subjectId(), head.number());
    }

    @Override
    public Map<String, Object> auditValues(Head head) {
        BomData d = load(head.revisionId());
        Map<String, Object> values = new HashMap<>(Map.of("partNumber", head.number(), "description", d.description(),
                "baseQuantity", d.baseQuantity(), "attributes", attributes.describe(AttributeTarget.BOM, d.attributes())));
        values.put("lines", describe(toJson(d)).items().stream().map(i -> i.label() + "（" + i.fields().entrySet().stream()
                .filter(f -> f.getValue() != null).map(f -> f.getKey() + " " + f.getValue())
                .collect(Collectors.joining("，")) + "）").toList());
        return values;
    }

    // ---- 共用 ----

    Map<Long, Component> components(Collection<Long> ids) {
        return ids.isEmpty() ? Map.of()
                : mapper.findComponents(ids).stream().collect(Collectors.toMap(Component::id, Function.identity()));
    }

    BomData parse(JsonNode content) {
        return json.treeToValue(content, BomData.class);
    }

    JsonNode toJson(BomData data) {
        return json.valueToTree(data);
    }
}
