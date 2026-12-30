package com.freeplm.phase;

import com.freeplm.access.CurrentUser;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.Texts;
import com.freeplm.form.FormDrafts;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.StateCategory;
import com.freeplm.lifecycle.LifecycleService;
import com.freeplm.lifecycle.LifecycleService.Phase;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.phase.PhaseGates.CheckResult;
import com.freeplm.phase.PhaseMapper.DedicatedPart;
import com.freeplm.phase.PhaseMapper.GateKind;
import com.freeplm.phase.PhaseMapper.GateRow;
import com.freeplm.phase.PhaseMapper.OpenReview;
import com.freeplm.phase.PhaseMapper.ReviewRow;
import com.freeplm.phase.PhaseMapper.SubjectRow;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 階段審查單的建立與人工確認。送簽與核准使用單據共用的流程。 */
@Service
class PhaseReviewService {

    record CheckView(CheckResult result, boolean canConfirm) {
    }

    /** retiring 只在目標階段為停產時提供，為只適用於這個產品的專用零件。 */
    record ReviewView(String fromLabel, String toLabel, boolean backward, boolean toRequiresEc, List<CheckView> checks,
            List<DedicatedPart> retiring) {
    }

    /** open 為進行中的審查單。targets 為可以選擇的目標階段，不能建立時為空。 */
    record SubjectReview(OpenReview open, List<Phase> targets) {
    }

    private final PhaseMapper mapper;
    private final PhaseGates gates;
    private final LifecycleService lifecycle;
    private final TeamService teams;
    private final FormDrafts drafts;
    private final FormReader forms;
    private final AuditService audit;
    private final JsonMapper json;

    PhaseReviewService(PhaseMapper mapper, PhaseGates gates, LifecycleService lifecycle, TeamService teams, FormDrafts drafts,
            FormReader forms, AuditService audit, JsonMapper json) {
        this.mapper = mapper;
        this.gates = gates;
        this.lifecycle = lifecycle;
        this.teams = teams;
        this.drafts = drafts;
        this.forms = forms;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public SubjectReview ofSubject(TeamSubject subject, CurrentUser me) {
        SubjectRow row = require(subject);
        OpenReview open = mapper.findOpen(subject);
        boolean closed = lifecycle.isClosed(subject);
        return new SubjectReview(open, open == null && !closed && teams.isManager(subject, me) ? adjacent(row.phaseId()) : List.of());
    }

    /** 目標只能是目前階段的下一個或前一個階段。標題依目標產生，之後可以修改。 */
    @Transactional
    public long create(TeamSubject subject, long targetPhaseId, String note, CurrentUser me) {
        SubjectRow row = require(subject);
        if (!teams.isManager(subject, me)) {
            throw ApiException.forbidden("manager_required", "只有團隊的經理可以建立階段審查單");
        }
        OpenReview open = mapper.findOpen(subject);
        if (open != null) {
            throw ApiException.conflict("review_exists", row.code() + " 已有進行中的階段審查單 " + open.formNumber());
        }
        Phase target = adjacent(row.phaseId()).stream().filter(p -> p.id() == targetPhaseId).findFirst()
                .orElseThrow(() -> ApiException.invalid("targetPhaseId", "phase_not_adjacent", "只能選擇目前階段的下一個或前一個階段"));
        List<Phase> phases = lifecycle.phasesWith(row.phaseId());
        boolean backward = indexOf(phases, targetPhaseId) < indexOf(phases, row.phaseId());
        String title = row.code() + (backward ? " 退回" : " 進入") + target.label() + "階段";
        long id = drafts.createForTeam(PhaseReviewExtension.TYPE, title, subject, me);
        mapper.insert(id, subject, row.phaseId(), targetPhaseId, Texts.orEmpty(note));
        return id;
    }

    private List<Phase> adjacent(long phaseId) {
        List<Phase> phases = lifecycle.phasesWith(phaseId);
        int current = indexOf(phases, phaseId);
        return IntStream.of(current + 1, current - 1).filter(i -> i >= 0 && i < phases.size()).mapToObj(phases::get).toList();
    }

    private static int indexOf(List<Phase> phases, long id) {
        return IntStream.range(0, phases.size()).filter(i -> phases.get(i).id() == id).findFirst().orElseThrow();
    }

    private SubjectRow require(TeamSubject subject) {
        SubjectRow row = mapper.lockSubject(subject);
        if (row == null) {
            throw ApiException.notFound(subject.kind() == TeamSubject.Kind.PRODUCT ? "產品" : "專案");
        }
        return row;
    }

    // ---- 檢視與確認 ----

    /** 草稿顯示目前的檢查結果，送簽後顯示當時保存的結果。 */
    @Transactional(readOnly = true)
    public ReviewView view(long formId, CurrentUser me) {
        ReviewRow review = mapper.find(formId);
        if (review == null) {
            throw ApiException.notFound("階段審查單");
        }
        List<CheckResult> results = review.gateResults() == null ? gates.run(review)
                : json.convertValue(review.gateResults(), new TypeReference<List<CheckResult>>() {
                });
        Map<Long, GateRow> rows = mapper.findGates(formId).stream().collect(Collectors.toMap(GateRow::id, g -> g));
        List<CheckView> checks = results.stream().map(r -> new CheckView(r, review.category() == StateCategory.DRAFT
                && r.kind() == GateKind.MANUAL && teams.hasRole(review.subject(), me.id(), rows.get(r.itemId()).teamRoleId()))).toList();
        return new ReviewView(review.fromLabel(), review.toLabel(), review.backward(), review.toRequiresEc(), checks,
                "DISCONTINUED".equals(review.toCategory()) && review.productId() != null
                        ? mapper.findOnlyForProduct(review.productId()) : null);
    }

    /** 由團隊中負責的角色確認；草稿期間可以重新確認或取消。 */
    @Transactional
    public ReviewView confirm(long formId, long itemId, String note, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        GateRow item = requireConfirmable(form, itemId, me);
        mapper.confirm(formId, itemId, me.id(), Texts.orEmpty(note));
        audit.record(me.id(), AuditAction.CHECK_CONFIRMED, target(form), null, Map.of("gateItem", item.description()), Texts.orNull(note));
        return view(formId, me);
    }

    @Transactional
    public ReviewView unconfirm(long formId, long itemId, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        GateRow item = requireConfirmable(form, itemId, me);
        if (mapper.unconfirm(formId, itemId) > 0) {
            audit.record(me.id(), AuditAction.CHECK_UNCONFIRMED, target(form), Map.of("gateItem", item.description()), null, null);
        }
        return view(formId, me);
    }

    private GateRow requireConfirmable(FormInfo form, long itemId, CurrentUser me) {
        GateRow item = mapper.findGates(form.id()).stream().filter(g -> g.id() == itemId && g.kind() == GateKind.MANUAL).findFirst()
                .orElseThrow(() -> ApiException.notFound("檢查項目"));
        if (form.category() != StateCategory.DRAFT) {
            throw ApiException.conflict("not_editable", "「" + form.stateLabel() + "」的單據不能修改檢查結果");
        }
        if (!teams.hasRole(form.team(), me.id(), item.teamRoleId())) {
            throw ApiException.forbidden("team_role_required", "只有團隊的" + item.teamRole() + "可以確認這個項目");
        }
        return item;
    }

    private static AuditService.Target target(FormInfo form) {
        return new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber());
    }
}
