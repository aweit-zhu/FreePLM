package com.freeplm.phase;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject.Kind;
import com.freeplm.phase.LifecycleConfig.GateConfig;
import com.freeplm.phase.LifecycleConfig.PhaseConfig;
import com.freeplm.phase.LifecycleSettingMapper.GateItemRow;
import com.freeplm.phase.LifecycleSettingMapper.TemplateRow;
import com.freeplm.phase.LifecycleSettingMapper.TemplateStatus;
import com.freeplm.phase.PhaseMapper.GateKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 產品與專案的階段設定。修改先存為草稿，發布後只有新建立的產品與專案套用。 */
@Service
class LifecycleSettingService {

    record Published(int versionNo, Instant publishedAt, LifecycleConfig config) {
    }

    record CheckOption(String code, String label) {
    }

    record RoleOption(long id, String label) {
    }

    /** draftVersion 為 0 代表沒有草稿。checks 與 teamRoles 為檢查項目可以選用的內容。 */
    record LifecycleView(Kind kind, Published published, LifecycleConfig draft, int draftVersion, List<CheckOption> checks,
            List<RoleOption> teamRoles) {
    }

    private final LifecycleSettingMapper mapper;
    private final TeamService teams;
    private final AuditService audit;

    LifecycleSettingService(LifecycleSettingMapper mapper, TeamService teams, AuditService audit) {
        this.mapper = mapper;
        this.teams = teams;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<LifecycleView> settings() {
        return Arrays.stream(Kind.values()).map(this::view).toList();
    }

    @Transactional
    public LifecycleView saveDraft(Kind kind, LifecycleConfig input, int version, long actorId) {
        mapper.lock(kind);
        LifecycleConfig config = normalize(kind, input);
        requireValid(kind, config);
        TemplateRow draft = mapper.find(kind, TemplateStatus.DRAFT);
        long id;
        if (draft == null) {
            OptimisticLock.check(version == 0 ? 1 : 0);
            id = mapper.insertDraft(kind, actorId);
        } else {
            id = draft.id();
            OptimisticLock.check(mapper.touch(id, version, actorId));
            clear(id);
        }
        for (int i = 0; i < config.phases().size(); i++) {
            PhaseConfig p = config.phases().get(i);
            long phaseId = mapper.insertPhase(id, p, i + 1);
            for (int j = 0; j < p.gates().size(); j++) {
                mapper.insertGate(phaseId, p.gates().get(j), j + 1);
            }
        }
        return view(kind);
    }

    @Transactional
    public LifecycleView discardDraft(Kind kind, int version) {
        mapper.lock(kind);
        TemplateRow draft = requireDraft(kind);
        clear(draft.id());
        OptimisticLock.check(mapper.deleteDraft(draft.id(), version));
        return view(kind);
    }

    @Transactional
    public LifecycleView publish(Kind kind, int version, long actorId) {
        mapper.lock(kind);
        TemplateRow draft = requireDraft(kind);
        LifecycleConfig config = config(draft.id());
        // 儲存草稿之後，檢查項目使用的角色可能已停用
        requireValid(kind, config);
        TemplateRow before = mapper.find(kind, TemplateStatus.ACTIVE);
        Map<String, Object> old = Map.of("versionNo", before.versionNo(), "phases", describe(kind, config(before.id())));
        mapper.retire(kind, actorId);
        OptimisticLock.check(mapper.activate(draft.id(), version, actorId));
        audit.recordChange(actorId, AuditAction.PUBLISHED,
                new AuditService.Target(AuditSubject.LIFECYCLE, draft.id(), kind == Kind.PRODUCT ? "產品" : "專案"), old,
                Map.of("versionNo", draft.versionNo(), "phases", describe(kind, config)), null);
        return view(kind);
    }

    /** 整理文字，並為新階段產生代碼。 */
    private LifecycleConfig normalize(Kind kind, LifecycleConfig input) {
        Set<String> known = new HashSet<>(mapper.findCodes(kind));
        Set<String> used = new HashSet<>();
        int next = 1;
        List<PhaseConfig> phases = new ArrayList<>();
        for (PhaseConfig p : input.phases()) {
            String code = p.code();
            if (code == null) {
                while (known.contains("P" + next)) {
                    next++;
                }
                code = "P" + next++;
            } else if (!known.contains(code)) {
                throw invalidCode(p);
            }
            if (!used.add(code)) {
                throw invalidCode(p);
            }
            phases.add(new PhaseConfig(code, p.label().strip(), p.category(), p.requiresEc(), p.gates().stream()
                    .map(g -> new GateConfig(g.kind(), g.checkCode(), g.description().strip(), g.teamRoleId(), g.required())).toList()));
        }
        return new LifecycleConfig(phases);
    }

    private static ApiException invalidCode(PhaseConfig p) {
        return ApiException.invalid("phases", "invalid_code", "階段「" + p.label() + "」的代碼不正確，請重新載入後再試");
    }

    private void requireValid(Kind kind, LifecycleConfig config) {
        List<FieldError> errors = LifecycleRules.check(kind, config, teams.activeRoles(kind).keySet());
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "invalid_lifecycle", errors.get(0).message(), errors);
        }
    }

    private TemplateRow requireDraft(Kind kind) {
        TemplateRow draft = mapper.find(kind, TemplateStatus.DRAFT);
        if (draft == null) {
            throw ApiException.conflict("no_draft", "沒有尚未發布的修改");
        }
        return draft;
    }

    private void clear(long templateId) {
        mapper.deleteGates(templateId);
        mapper.deletePhases(templateId);
    }

    private LifecycleConfig config(long templateId) {
        Map<Long, List<GateItemRow>> gates = mapper.findGates(templateId).stream()
                .collect(Collectors.groupingBy(GateItemRow::phaseId));
        return new LifecycleConfig(mapper.findPhases(templateId).stream()
                .map(p -> new PhaseConfig(p.code(), p.label(), p.category(), p.requiresEc(), gates.getOrDefault(p.id(), List.of()).stream()
                        .map(g -> new GateConfig(g.kind(), g.checkCode(), g.description(), g.teamRoleId(), g.required())).toList()))
                .toList());
    }

    private LifecycleView view(Kind kind) {
        TemplateRow active = mapper.find(kind, TemplateStatus.ACTIVE);
        TemplateRow draft = mapper.find(kind, TemplateStatus.DRAFT);
        return new LifecycleView(kind, new Published(active.versionNo(), active.updatedAt(), config(active.id())),
                draft == null ? null : config(draft.id()), draft == null ? 0 : draft.version(),
                Arrays.stream(PhaseCheck.values()).filter(c -> c.kind == kind).map(c -> new CheckOption(c.name(), c.label)).toList(),
                teams.activeRoles(kind).entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .map(r -> new RoleOption(r.getKey(), r.getValue())).toList());
    }

    /** 以文字表示階段，供稽核使用。 */
    private List<String> describe(Kind kind, LifecycleConfig config) {
        Map<Long, String> roles = teams.activeRoles(kind);
        return config.phases().stream().map(p -> p.label() + "（" + p.category().label + (p.requiresEc() ? "，必須走 EC" : "")
                + p.gates().stream().map(g -> "，" + (g.required() ? "必要" : "非必要") + "檢查：" + g.description()
                        + (g.kind() == GateKind.AUTO ? "" : "／" + Objects.requireNonNullElse(roles.get(g.teamRoleId()), "已停用的角色")))
                        .collect(Collectors.joining()) + "）").toList();
    }
}
