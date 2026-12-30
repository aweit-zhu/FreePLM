package com.freeplm.form;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.Texts;
import com.freeplm.form.FormActions.HandlerInfo;
import com.freeplm.form.FormConfig.Action;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormConfig.FieldOptions;
import com.freeplm.form.FormConfig.NumberReset;
import com.freeplm.form.FormConfig.State;
import com.freeplm.form.FormConfig.Transition;
import com.freeplm.form.FormTypeMapper.TypeRow;
import com.freeplm.form.FormTypeMapper.VersionRow;
import com.freeplm.integration.ProgramService;
import com.freeplm.integration.ProgramService.Endpoint;
import com.freeplm.lifecycle.TeamService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 單據類型的設定。修改先存為草稿，發布後產生新版本；既有單據沿用開立時的版本。 */
@Service
class FormTypeService {

    /** 供建立與篩選單據使用，內容為最新發布的版本。 */
    record FormTypeView(long id, String code, String name, boolean active, boolean canCreate, List<Field> fields, List<State> states) {
    }

    record Published(int versionNo, Instant publishedAt, FormConfig config) {
    }

    /** published 為空代表尚未發布；draft 為空代表沒有尚未發布的修改。 */
    record FormTypeSettings(long id, String code, boolean builtin, boolean active, Published published, FormConfig draft,
            int version) {
    }

    record Choice(long id, String label) {
    }

    /** endpoints 為使用中的外部程式，handlers 為內建動作。 */
    record FormTypeOptions(List<HandlerInfo> handlers, List<Choice> teamRoles, List<Choice> endpoints) {
    }

    private final FormTypeMapper mapper;
    private final FormActions actions;
    private final TeamService teams;
    private final ProgramService programs;
    private final FormApprovals approvals;
    private final AuditService audit;
    private final JsonMapper json;

    FormTypeService(FormTypeMapper mapper, FormActions actions, TeamService teams, ProgramService programs, FormApprovals approvals,
            AuditService audit, JsonMapper json) {
        this.mapper = mapper;
        this.actions = actions;
        this.teams = teams;
        this.programs = programs;
        this.approvals = approvals;
        this.audit = audit;
        this.json = json;
    }

    // ---- 使用 ----

    /** 使用中的單據類型，以及已停用但有單據的類型。 */
    @Transactional(readOnly = true)
    public List<FormTypeView> available(CurrentUser me) {
        Set<Long> used = mapper.findUsedTypeIds();
        return mapper.findTypes().stream().filter(t -> t.activeVersionId() != null && (t.active() || used.contains(t.id()))).map(t -> {
            FormConfig config = config(t.activeVersionId());
            return new FormTypeView(t.id(), t.code(), config.name(), t.active(), t.active() && canCreate(t, me), config.fields(), config.states());
        }).toList();
    }

    /** 取得可以開立新單據的類型。 */
    TypeRow requireCreatable(long typeId, CurrentUser me) {
        TypeRow type = requireAvailable(typeId);
        if (!canCreate(type, me)) {
            throw ApiException.forbidden("permission_required", "你的角色沒有建立這種單據的權限");
        }
        return type;
    }

    TypeRow requireAvailable(long typeId) {
        TypeRow type = mapper.findType(typeId);
        if (type == null || !type.active() || type.activeVersionId() == null) {
            throw ApiException.invalid("typeId", "type_unavailable", "這種單據不存在、尚未發布或已停用");
        }
        return type;
    }

    long idOf(String typeCode) {
        return mapper.findTypes().stream().filter(t -> t.code().equals(typeCode)).findFirst().orElseThrow().id();
    }

    private static boolean canCreate(TypeRow type, CurrentUser me) {
        return type.createPermission() != null && me.permissions().contains(type.createPermission());
    }

    /** 空值代表由團隊角色決定。 */
    String createPermission(long typeId) {
        return mapper.findType(typeId).createPermission();
    }

    /** 已發布的版本內容不會改變。 */
    FormConfig config(long versionId) {
        VersionRow v = mapper.findVersion(versionId);
        return new FormConfig(v.name(), v.numberPattern(), v.numberReset(),
                mapper.findFields(versionId).stream().map(f -> new Field(f.key(), f.label(), f.dataType(), f.requiredAt(),
                        json.treeToValue(f.options(), FieldOptions.class), f.searchable(), f.locked())).toList(),
                mapper.findStates(versionId), mapper.findTransitions(versionId),
                mapper.findActions(versionId).stream().map(a -> new Action(a.event(), a.handler(), a.endpointId(),
                        json.convertValue(a.settings(), new TypeReference<Map<String, Object>>() {
                        }), a.locked())).toList());
    }

    // ---- 設定 ----

    @Transactional(readOnly = true)
    public List<FormTypeSettings> settings() {
        return mapper.findTypes().stream().map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public FormTypeOptions options() {
        return new FormTypeOptions(actions.list(mapper.findTypes().stream().map(TypeRow::code).toList()),
                teams.activeRoles().entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .map(r -> new Choice(r.getKey(), r.getValue())).toList(),
                programs.endpoints().stream().filter(Endpoint::active).map(p -> new Choice(p.id(), p.name())).toList());
    }

    @Transactional
    public FormTypeSettings create(String code, String name, long actorId) {
        String normalized = Texts.code(code);
        if (mapper.codeExists(normalized)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的單據類型");
        }
        long id = mapper.insertType(normalized, Permission.FORM_CREATE.code(),
                json.valueToTree(defaults(normalized, name.strip())), actorId);
        audit.record(actorId, AuditAction.CREATE, target(id, normalized), null, Map.of("code", normalized, "name", name.strip()),
                null);
        return view(mapper.findType(id));
    }

    /** 內建單據的核心屬性、狀態、切換與動作不能移除。 */
    @Transactional
    public FormTypeSettings saveDraft(long id, FormConfig input, int version, long actorId) {
        TypeRow type = lock(id);
        FormConfig base = type.activeVersionId() == null ? null : config(type.activeVersionId());
        FormConfig config = normalize(type, input, base);
        if (base != null) {
            requireValid(FormConfigRules.checkLocked(base, config));
        }
        OptimisticLock.check(mapper.updateType(id, json.valueToTree(config), type.active(), version, actorId));
        return view(mapper.findType(id));
    }

    @Transactional
    public FormTypeSettings discardDraft(long id, int version, long actorId) {
        TypeRow type = lock(id);
        if (type.activeVersionId() == null) {
            throw ApiException.conflict("not_published", "尚未發布過的單據類型不能放棄修改");
        }
        OptimisticLock.check(mapper.updateType(id, null, type.active(), version, actorId));
        return view(mapper.findType(id));
    }

    @Transactional
    public FormTypeSettings publish(long id, int version, long actorId) {
        TypeRow type = lock(id);
        if (type.draft() == null) {
            throw ApiException.conflict("no_draft", "沒有尚未發布的修改");
        }
        FormConfig config = json.treeToValue(type.draft(), FormConfig.class);
        Set<Long> endpoints = programs.endpoints().stream().filter(Endpoint::active).map(Endpoint::id).collect(Collectors.toSet());
        List<FieldError> errors = new ArrayList<>(FormConfigRules.check(config, teams.activeRoles().keySet(),
                h -> actions.available(h, type.code()), endpoints::contains));
        errors.addAll(approvals.checkPublish(id, type.code(), config));
        String conflict = mapper.findNameByPattern(id, config.numberPattern());
        if (conflict != null) {
            errors.add(new FieldError("numberPattern", "duplicate_pattern", "編號格式與「" + conflict + "」相同，會產生重複編號"));
        }
        requireValid(errors);
        Map<String, Object> before = type.activeVersionId() == null ? Map.of() : snapshot(config(type.activeVersionId()));
        OptimisticLock.check(mapper.updateType(id, null, type.active(), version, actorId));
        mapper.retire(id);
        long versionId = mapper.insertVersion(id, config, actorId);
        for (int i = 0; i < config.fields().size(); i++) {
            Field f = config.fields().get(i);
            mapper.insertField(versionId, f, json.valueToTree(f.options()), i + 1);
        }
        for (int i = 0; i < config.states().size(); i++) {
            mapper.insertState(versionId, config.states().get(i), i + 1);
        }
        config.transitions().forEach(t -> mapper.insertTransition(versionId, t));
        for (int i = 0; i < config.actions().size(); i++) {
            Action a = config.actions().get(i);
            mapper.insertAction(versionId, a, a.endpointId() == null ? "BUILTIN" : "EXTERNAL", json.valueToTree(a.settings()), i + 1);
        }
        FormTypeSettings after = view(mapper.findType(id));
        Map<String, Object> values = new java.util.LinkedHashMap<>(snapshot(config));
        values.put("versionNo", after.published().versionNo());
        audit.recordChange(actorId, AuditAction.PUBLISHED, target(id, type.code()), before, values, null);
        return after;
    }

    /** 停用後不能開立新單據，既有單據不受影響。 */
    @Transactional
    public FormTypeSettings setActive(long id, boolean active, int version, long actorId) {
        TypeRow type = lock(id);
        OptimisticLock.check(mapper.updateType(id, type.draft(), active, version, actorId));
        if (active != type.active()) {
            audit.record(actorId, active ? AuditAction.ACTIVATE : AuditAction.DEACTIVATE, target(id, type.code()));
        }
        return view(mapper.findType(id));
    }

    /** 整理文字、決定鎖定項目，並為新屬性產生代碼。 */
    private FormConfig normalize(TypeRow type, FormConfig c, FormConfig base) {
        Set<String> known = new HashSet<>(mapper.findFieldKeys(type.id()));
        if (type.draft() != null) {
            json.treeToValue(type.draft(), FormConfig.class).fields().forEach(f -> known.add(f.key()));
        }
        int next = known.stream().filter(k -> k.matches("f\\d+")).mapToInt(k -> Integer.parseInt(k.substring(1))).max().orElse(0);
        List<Field> fields = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Field f : c.fields()) {
            String key = f.key() == null ? "f" + ++next : f.key();
            if (f.key() != null && !known.contains(key) || !used.add(key)) {
                throw ApiException.invalid("fields", "invalid_key", "屬性「" + f.label() + "」的代碼不正確，請重新載入後再試");
            }
            FieldOptions o = f.options();
            fields.add(new Field(key, f.label().strip(), f.dataType(), f.requiredAt(),
                    new FieldOptions(o.choices().stream().map(String::strip).toList(), o.maxLength(), o.min(), o.max()),
                    f.searchable(), base != null && base.fields().stream().anyMatch(b -> b.locked() && b.key().equals(key))));
        }
        return new FormConfig(c.name().strip(), c.numberPattern().strip(), c.numberReset(), fields,
                c.states().stream().map(s -> new State(s.code(), s.label().strip(), s.category(),
                        base != null && base.states().stream().anyMatch(b -> b.locked() && b.code().equals(s.code())))).toList(),
                c.transitions().stream().map(t -> new Transition(t.from(), t.to(), t.event(), t.teamRoleId(),
                        base != null && base.transitions().stream().anyMatch(b -> b.locked() && FormConfigRules.same(b, t)))).toList(),
                c.actions().stream().map(a -> new Action(a.event(), a.handler(), a.endpointId(), a.settings(),
                        base != null && base.actions().stream().anyMatch(b -> b.locked() && FormConfigRules.same(b, a)))).toList());
    }

    /** 新單據類型的預設狀態與切換，管理員可再調整。 */
    private static FormConfig defaults(String code, String name) {
        return new FormConfig(name, code + "-{YYYY}-{SEQ:4}", NumberReset.YEARLY, List.of(),
                List.of(new State("DRAFT", "草稿", StateCategory.DRAFT, false),
                        new State("IN_REVIEW", "簽核中", StateCategory.IN_REVIEW, false),
                        new State("APPROVED", "已核准", StateCategory.COMPLETED, false),
                        new State("REJECTED", "已否決", StateCategory.TERMINATED, false),
                        new State("CANCELLED", "已取消", StateCategory.TERMINATED, false)),
                List.of(new Transition("DRAFT", "IN_REVIEW", FormEvent.SUBMIT, null, false),
                        new Transition("IN_REVIEW", "APPROVED", FormEvent.APPROVE, null, false),
                        new Transition("IN_REVIEW", "DRAFT", FormEvent.RETURN, null, false),
                        new Transition("IN_REVIEW", "DRAFT", FormEvent.WITHDRAW, null, false),
                        new Transition("IN_REVIEW", "REJECTED", FormEvent.REJECT, null, false),
                        new Transition("DRAFT", "CANCELLED", FormEvent.CANCEL, null, false)),
                List.of());
    }

    private TypeRow lock(long id) {
        if (mapper.lockType(id) == null) {
            throw ApiException.notFound("單據類型");
        }
        return mapper.findType(id);
    }

    private static void requireValid(List<FieldError> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "invalid_config", errors.get(0).message(), errors);
        }
    }

    private FormTypeSettings view(TypeRow t) {
        Published published = null;
        if (t.activeVersionId() != null) {
            VersionRow v = mapper.findVersion(t.activeVersionId());
            published = new Published(v.versionNo(), v.publishedAt(), config(v.id()));
        }
        JsonNode draft = t.draft();
        return new FormTypeSettings(t.id(), t.code(), t.builtin(), t.active(), published,
                draft == null ? null : json.treeToValue(draft, FormConfig.class), t.version());
    }

    private static AuditService.Target target(long id, String code) {
        return new AuditService.Target(AuditSubject.FORM_TYPE, id, code);
    }

    private Map<String, Object> snapshot(FormConfig c) {
        Map<Long, String> roles = teams.activeRoles();
        Map<Long, String> endpoints = programs.endpoints().stream().collect(Collectors.toMap(Endpoint::id, Endpoint::name));
        return Map.of("name", c.name(), "numberPattern", c.numberPattern(), "numberReset", c.numberReset().label(),
                "fields", c.fields().stream().map(f -> f.label() + "（" + f.dataType().label() + "，" + switch (f.requiredAt()) {
                    case CREATE -> "建立時必填";
                    case SUBMIT -> "送簽時必填";
                    case OPTIONAL -> "選填";
                } + (f.searchable() ? "，可查詢" : "")
                        + (f.options().choices().isEmpty() ? "" : "，選項：" + String.join("/", f.options().choices())) + "）").toList(),
                "states", c.states().stream().map(s -> s.label() + "（" + s.category().label() + "）").toList(),
                "transitions", c.transitions().stream().map(t -> c.state(t.from()).label() + " → " + c.state(t.to()).label()
                        + "（" + t.event().label()
                        + (t.teamRoleId() == null ? "" : "，" + Objects.requireNonNullElse(roles.get(t.teamRoleId()), "已停用的角色"))
                        + "）").toList(),
                "actions", c.actions().stream().map(a -> a.event().label() + "："
                        + (a.endpointId() == null ? a.handler() : "呼叫「" + endpoints.get(a.endpointId()) + "」")).toList());
    }
}
