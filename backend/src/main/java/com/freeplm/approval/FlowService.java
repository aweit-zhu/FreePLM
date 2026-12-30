package com.freeplm.approval;

import com.freeplm.approval.Flow.Assignee;
import com.freeplm.approval.Flow.Condition;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.Flow.WaitMode;
import com.freeplm.approval.FlowMapper.AssigneeRow;
import com.freeplm.approval.FlowMapper.FlowRow;
import com.freeplm.approval.FlowMapper.FlowStatus;
import com.freeplm.approval.FormFacts.Fact;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.TypeInfo;
import com.freeplm.integration.ProgramClient.BuiltinProgram;
import com.freeplm.integration.ProgramOutput;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 簽核流程的設定。修改先存為草稿，發布後只影響之後送簽的單據。 */
@Service
class FlowService {

    record Published(int versionNo, Instant publishedAt, List<Step> steps) {
    }

    /** draftVersion 為 0 代表沒有草稿。fields 與 facts 為可用於條件的內容。 */
    record FlowView(long typeId, String typeCode, String typeName, boolean typeActive, Published published, List<Step> draft,
            int draftVersion, List<Field> fields, List<Fact> facts) {
    }

    record RoleOption(long id, String label) {
    }

    record EndpointOption(long id, String name, boolean active, List<ProgramOutput> outputs) {
    }

    record Options(List<RoleOption> teamRoles, List<BuiltinProgram> builtins, List<EndpointOption> endpoints) {
    }

    private final FlowMapper mapper;
    private final FlowRules rules;
    private final FlowOptions options;
    private final FormReader forms;
    private final AuditService audit;
    private final JsonMapper json;

    FlowService(FlowMapper mapper, FlowRules rules, FlowOptions options, FormReader forms, AuditService audit, JsonMapper json) {
        this.mapper = mapper;
        this.rules = rules;
        this.options = options;
        this.forms = forms;
        this.audit = audit;
        this.json = json;
    }

    Options options() {
        return new Options(options.roles().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(r -> new RoleOption(r.getKey(), r.getValue())).toList(), options.builtins(),
                options.endpoints().stream().map(e -> new EndpointOption(e.id(), e.name(), e.active(), e.outputs())).toList());
    }

    @Transactional(readOnly = true)
    public List<FlowView> flows() {
        return forms.types().stream().map(this::view).toList();
    }

    @Transactional
    public FlowView saveDraft(long typeId, List<Step> steps, int version, long actorId) {
        TypeInfo type = forms.lockType(typeId);
        Set<String> keys = new HashSet<>();
        if (!steps.stream().allMatch(s -> keys.add(s.key()))) {
            throw ApiException.invalid("steps", "duplicate_key", "關卡代碼重複，請重新載入後再試");
        }
        FlowRow draft = mapper.find(typeId, FlowStatus.DRAFT);
        long id;
        if (draft == null) {
            OptimisticLock.check(version == 0 ? 1 : 0);
            id = mapper.insertDraft(typeId, actorId);
        } else {
            id = draft.id();
            OptimisticLock.check(mapper.touchDraft(id, version, actorId));
            mapper.deleteSteps(id);
        }
        try {
            insertSteps(id, steps);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.invalid("steps", "invalid_reference", "關卡使用的角色、人員或程式不存在，請重新載入後再試");
        }
        return view(type);
    }

    private void insertSteps(long id, List<Step> steps) {
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            long stepId = mapper.insertStep(id, i + 1, new Step(s.key(), s.name().strip(), s.kind(), s.mode(), s.assignees(),
                    s.handler(), s.endpointId(), s.waitMode(), s.dueDays(), s.condition()),
                    s.condition() == null ? null : json.valueToTree(s.condition()));
            Set<Assignee> seen = new HashSet<>();
            for (Assignee a : s.assignees()) {
                if ((a.teamRoleId() == null) != (a.userId() == null) && seen.add(new Assignee(a.teamRoleId(), a.userId(), null))) {
                    mapper.insertAssignee(stepId, a.teamRoleId(), a.userId());
                }
            }
        }
    }

    @Transactional
    public FlowView discardDraft(long typeId, int version) {
        TypeInfo type = forms.lockType(typeId);
        FlowRow draft = requireDraft(typeId);
        mapper.deleteSteps(draft.id());
        OptimisticLock.check(mapper.deleteDraft(draft.id(), version));
        return view(type);
    }

    @Transactional
    public FlowView publish(long typeId, int version, long actorId) {
        TypeInfo type = forms.lockType(typeId);
        FlowRow draft = requireDraft(typeId);
        List<Step> steps = steps(draft.id());
        List<FieldError> errors = rules.check(steps, type.code(), type.config(), mapper::userActive);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "invalid_flow", errors.get(0).message(), errors);
        }
        FlowRow before = mapper.find(typeId, FlowStatus.ACTIVE);
        Map<String, Object> old = before == null ? Map.of() : Map.of("versionNo", before.versionNo(), "steps", describe(steps(before.id())));
        mapper.retire(typeId);
        OptimisticLock.check(mapper.activate(draft.id(), version, actorId));
        audit.recordChange(actorId, AuditAction.PUBLISHED,
                new AuditService.Target(AuditSubject.APPROVAL_FLOW, typeId, type.name()), old,
                Map.of("versionNo", draft.versionNo(), "steps", describe(steps)), null);
        return view(type);
    }

    private FlowRow requireDraft(long typeId) {
        FlowRow draft = mapper.find(typeId, FlowStatus.DRAFT);
        if (draft == null) {
            throw ApiException.conflict("no_draft", "沒有尚未發布的修改");
        }
        return draft;
    }

    List<Step> steps(long templateId) {
        Map<Long, List<AssigneeRow>> assignees = mapper.findAssignees(templateId).stream()
                .collect(Collectors.groupingBy(AssigneeRow::templateStepId));
        return mapper.findSteps(templateId).stream().map(s -> new Step(s.stepKey(), s.name(), s.kind(), s.mode(),
                assignees.getOrDefault(s.id(), List.of()).stream().map(a -> new Assignee(a.teamRoleId(), a.userId(), a.userName())).toList(),
                s.handlerCode(), s.endpointId(), s.waitMode(), s.dueDays(),
                s.condition() == null ? null : json.treeToValue(s.condition(), Condition.class))).toList();
    }

    private FlowView view(TypeInfo t) {
        FlowRow active = mapper.find(t.id(), FlowStatus.ACTIVE);
        FlowRow draft = mapper.find(t.id(), FlowStatus.DRAFT);
        return new FlowView(t.id(), t.code(), t.name(), t.active(),
                active == null ? null : new Published(active.versionNo(), active.publishedAt(), steps(active.id())),
                draft == null ? null : steps(draft.id()), draft == null ? 0 : draft.version(),
                t.config().fields().stream().filter(Field::stored).toList(), options.facts(t.code()));
    }

    /** 以文字表示關卡，供稽核使用。 */
    private List<String> describe(List<Step> steps) {
        Map<Long, String> roles = options.roles();
        return steps.stream().map(s -> {
            String detail;
            if (s.kind() == StepKind.MANUAL) {
                detail = s.assignees().stream().map(a -> a.userId() != null ? a.userName()
                        : Objects.requireNonNullElse(roles.get(a.teamRoleId()), "已停用的角色")).collect(Collectors.joining("、"))
                        + (s.mode() == Flow.Mode.ALL ? "，會簽" : "，或簽");
            } else {
                var program = options.program(s);
                detail = "程式 " + (program == null ? s.handler() : program.name()) + (s.waitMode() == WaitMode.CALLBACK ? "，等待回呼" : "");
            }
            return s.name() + "（" + detail + "，" + s.dueDays() + " 天" + (s.condition() == null ? "" : "，有條件") + "）";
        }).toList();
    }
}
