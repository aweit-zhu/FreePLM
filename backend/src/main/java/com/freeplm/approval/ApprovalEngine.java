package com.freeplm.approval;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.access.PermissionHolders;
import com.freeplm.approval.ApprovalMapper.CallRow;
import com.freeplm.approval.ApprovalMapper.CallStatus;
import com.freeplm.approval.ApprovalMapper.Owner;
import com.freeplm.approval.ApprovalMapper.Round;
import com.freeplm.approval.ApprovalMapper.RoundStatus;
import com.freeplm.approval.ApprovalMapper.StepRow;
import com.freeplm.approval.ApprovalMapper.StepStatus;
import com.freeplm.approval.ApprovalMapper.TaskRow;
import com.freeplm.approval.ApprovalMapper.TaskStatus;
import com.freeplm.approval.Conditions.Outcome;
import com.freeplm.approval.Flow.Assignee;
import com.freeplm.approval.Flow.Condition;
import com.freeplm.approval.Flow.Mode;
import com.freeplm.approval.Flow.Rule;
import com.freeplm.approval.Flow.Source;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.FlowMapper.FlowRow;
import com.freeplm.approval.FlowMapper.FlowStatus;
import com.freeplm.approval.FormFacts.Fact;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.ApiException;
import com.freeplm.common.Texts;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormLifecycle;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.FormReader;
import com.freeplm.form.StateCategory;
import com.freeplm.integration.ProgramOutput;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.WorkflowProgram.ProgramResponse;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 簽核引擎。每個操作先鎖定單據再讀取最新狀態，因此或簽、回呼與撤回同時發生時只有先完成者生效。
 * 最後一關通過時，單據的核准動作與簽核結果在同一交易，任一失敗則全部回復。
 */
@Service
class ApprovalEngine implements ApprovalProgress {

    enum Decision {
        APPROVE(TaskStatus.APPROVED), RETURN(TaskStatus.RETURNED), REJECT(TaskStatus.REJECTED);

        final TaskStatus status;

        Decision(TaskStatus status) {
            this.status = status;
        }
    }

    enum Accepted {
        APPLIED, DUPLICATE, CLOSED
    }

    private final ApprovalMapper mapper;
    private final FlowMapper flowMapper;
    private final FlowService flows;
    private final FlowOptions options;
    private final DelegationService delegations;
    private final FormReader forms;
    private final FormLifecycle lifecycle;
    private final TeamService teams;
    private final PermissionHolders holders;
    private final List<FinalConfirmation> confirmations;
    private final NotificationService notifications;
    private final AuditService audit;
    private final JsonMapper json;

    ApprovalEngine(ApprovalMapper mapper, FlowMapper flowMapper, FlowService flows, FlowOptions options,
            DelegationService delegations, FormReader forms, FormLifecycle lifecycle, TeamService teams, PermissionHolders holders,
            List<FinalConfirmation> confirmations, NotificationService notifications, AuditService audit, JsonMapper json) {
        this.mapper = mapper;
        this.flowMapper = flowMapper;
        this.flows = flows;
        this.options = options;
        this.delegations = delegations;
        this.forms = forms;
        this.lifecycle = lifecycle;
        this.teams = teams;
        this.holders = holders;
        this.confirmations = confirmations;
        this.notifications = notifications;
        this.audit = audit;
        this.json = json;
    }

    // ---- 送簽與撤回 ----

    /** 固定目前的流程與簽核人後送簽。 */
    @Transactional
    public void submit(long formId, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        requireOwner(form, me);
        if (form.category() != StateCategory.DRAFT) {
            throw ApiException.conflict("invalid_transition", "「" + form.stateLabel() + "」的單據不能送簽");
        }
        FlowRow flow = flowMapper.find(form.typeId(), FlowStatus.ACTIVE);
        if (flow == null) {
            throw ApiException.conflict("no_flow", "「" + form.typeName() + "」尚未設定簽核流程，請聯絡系統管理員");
        }
        List<Step> steps = flows.steps(flow.id());
        List<Set<Long>> assignees = resolveAssignees(form, steps);
        lifecycle.fire(formId, FormEvent.SUBMIT, null, me.id(), null);
        long instanceId = mapper.insertRound(formId, flow.id(), form.ownerId());
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            long stepId = mapper.insertStep(instanceId, i + 1, s, s.condition() == null ? null : json.valueToTree(s.condition()));
            assignees.get(i).forEach(u -> mapper.insertTask(stepId, u));
        }
        advance(forms.get(formId), instanceId, 0, me.id());
    }

    /** 有條件的關卡也先確認有人可以簽核，避免走到一半才卡住。 */
    private List<Set<Long>> resolveAssignees(FormInfo form, List<Step> steps) {
        Map<Long, String> roles = teams.activeRoles();
        List<Set<Long>> result = new ArrayList<>();
        List<FieldError> errors = new ArrayList<>();
        for (Step s : steps) {
            Set<Long> people = new LinkedHashSet<>();
            List<String> wanted = new ArrayList<>();
            for (Assignee a : s.assignees()) {
                if (a.teamRoleId() != null) {
                    people.addAll(teams.activeHolders(form.team(), a.teamRoleId()));
                    wanted.add(roles.getOrDefault(a.teamRoleId(), "已停用的角色"));
                } else {
                    if (flowMapper.userActive(a.userId())) {
                        people.add(a.userId());
                    }
                    wanted.add(a.userName());
                }
            }
            boolean excluded = people.remove(form.ownerId());
            if (s.kind() == StepKind.MANUAL && people.isEmpty()) {
                errors.add(new FieldError("approval", "no_assignee", "「" + s.name() + "」沒有可簽核的人員：" + form.teamLabel()
                        + " 團隊需要" + String.join("或", wanted) + (excluded ? "，且申請人不能簽核自己的單據" : "")));
            }
            result.add(people);
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "no_assignee", errors.get(0).message(), errors);
        }
        return result;
    }

    @Transactional
    public void withdraw(long formId, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        requireOwner(form, me);
        Round round = mapper.findOpenRound(formId);
        if (round == null) {
            throw ApiException.conflict("not_in_review", "這張單據不在簽核中");
        }
        close(formId, round.id(), RoundStatus.WITHDRAWN);
        lifecycle.fire(formId, FormEvent.WITHDRAW, null, me.id(), null);
    }

    // ---- 人工關卡 ----

    @Transactional
    public void decide(long taskId, Decision decision, String comment, CurrentUser me) {
        Owner owner = requireFound(mapper.findTaskOwner(taskId), "簽核任務");
        FormInfo form = forms.lock(owner.formId());
        TaskRow task = mapper.findTask(taskId);
        StepRow step = mapper.findStep(owner.stepId());
        if (task.assigneeId() != me.id() && !delegations.active(me.id(), task.assigneeId())) {
            throw ApiException.forbidden("not_assignee", "你不是這一關的簽核人，或代理期間已經結束");
        }
        if (task.status() == TaskStatus.WAITING) {
            throw ApiException.conflict("not_active", "還沒有輪到「" + step.name() + "」");
        }
        if (task.status() != TaskStatus.PENDING) {
            throw ApiException.conflict("task_closed", "這個任務已經處理或取消，請重新整理");
        }
        if (isApplicant(form, me.id())) {
            throw ApiException.forbidden("self_approval", "不能簽核自己申請的單據，包含以代理人身分簽核");
        }
        String text = Texts.orNull(comment);
        if (decision != Decision.APPROVE && text == null) {
            throw ApiException.invalid("comment", "comment_required", "退回或否決時必須填寫意見");
        }
        mapper.decideTask(taskId, decision.status, me.id(), text);
        if (decision != Decision.APPROVE) {
            stop(form, owner.instanceId(), decision == Decision.RETURN, me.id(), text);
        } else if (step.mode() == Mode.ANY || mapper.findTasks(step.id()).stream().noneMatch(t -> t.status() == TaskStatus.PENDING)) {
            mapper.cancelTasksOfStep(step.id());
            mapper.updateStep(step.id(), StepStatus.PASSED, null);
            advance(form, owner.instanceId(), step.stepNo(), me.id());
        }
    }

    @Transactional
    public void reassign(long taskId, long userId, String reason, CurrentUser me) {
        Owner owner = requireFound(mapper.findTaskOwner(taskId), "簽核任務");
        FormInfo form = forms.lock(owner.formId());
        TaskRow task = mapper.findTask(taskId);
        StepRow step = mapper.findStep(owner.stepId());
        if (task.status() != TaskStatus.PENDING && task.status() != TaskStatus.WAITING) {
            throw ApiException.conflict("task_closed", "這個任務已經處理或取消，不能改派");
        }
        if (!flowMapper.userActive(userId)) {
            throw ApiException.invalid("userId", "user_unavailable", "這位人員不存在或已停用");
        }
        if (isApplicant(form, userId)) {
            throw ApiException.invalid("userId", "self_approval", "不能改派給單據的申請人");
        }
        if (mapper.findTasks(step.id()).stream().anyMatch(t -> t.assigneeId() == userId && t.status() != TaskStatus.REASSIGNED)) {
            throw ApiException.invalid("userId", "duplicate_assignee", "這位人員在同一關卡已經有任務");
        }
        mapper.markReassigned(taskId, me.id(), reason.strip());
        mapper.insertReassigned(task, userId);
        String name = mapper.findTasks(step.id()).stream().filter(t -> t.assigneeId() == userId && t.status() != TaskStatus.REASSIGNED)
                .findFirst().orElseThrow().assigneeName();
        audit.record(me.id(), AuditAction.TASK_REASSIGNED, target(form), Map.of("step", step.name(), "assignee", task.assigneeName()),
                Map.of("step", step.name(), "assignee", name), reason.strip());
        if (task.status() == TaskStatus.PENDING) {
            notifyPending(form, step, List.of(userId));
        }
    }

    // ---- 程式關卡 ----

    /** 對方已收到，等待回呼。對方可能在回覆之前就先回呼，此時不改變已有的結果。 */
    @Transactional
    public void awaitCallback(long callId) {
        CallRow call = lockCall(callId);
        if (call.status() == CallStatus.PENDING || call.status() == CallStatus.RETRYING) {
            mapper.awaitCallback(callId, mapper.findStep(call.stepId()).dueDays());
        }
    }

    @Transactional
    public void scheduleRetry(long callId, String error, long delayMillis) {
        if (lockCall(callId).status().open()) {
            mapper.retryCall(callId, error, delayMillis);
        }
    }

    /** 採用程式的結果。只有仍在等待中的呼叫會被採用。 */
    @Transactional
    public Accepted accept(long callId, ProgramResponse response) {
        CallRow call = lockCall(callId);
        if (!call.status().open()) {
            return call.status() == CallStatus.SUCCEEDED ? Accepted.DUPLICATE : Accepted.CLOSED;
        }
        StepRow step = mapper.findStep(call.stepId());
        ObjectNode output = json.valueToTree(response.outputs() == null ? Map.of() : response.outputs());
        mapper.succeedCall(callId, response.result(), response.message(), output);
        FormInfo form = forms.get(mapper.findCallOwner(callId).formId());
        String problem = switch (response.result()) {
            case PASS, ADD_APPROVAL -> missingOutput(step, output);
            default -> null;
        };
        apply(form, step, response.result(), response.message(), null, problem);
        return Accepted.APPLIED;
    }

    /** 重試後仍失敗，或採用結果時發生錯誤：停在這一關並通知管理員，不視為通過。單據本身需要修正時也通知申請人。 */
    @Transactional
    public void fail(long callId, String error, boolean notifyApplicant) {
        CallRow call = lockCall(callId);
        if (call.status().open()) {
            mapper.failCall(callId, error);
            FormInfo form = forms.get(mapper.findCallOwner(callId).formId());
            StepRow step = mapper.findStep(call.stepId());
            markError(form, step, error);
            if (notifyApplicant) {
                notifications.send(List.of(form.ownerId()), NotificationType.PROGRAM_FAILED, "FORM", form.id(), errorMessage(form, step, error));
            }
        }
    }

    /** 以新的識別碼重新呼叫，之前的呼叫不再接受結果。 */
    @Transactional
    public void retry(long stepId, CurrentUser me) {
        Owner owner = requireFound(mapper.findStepOwner(stepId), "關卡");
        FormInfo form = forms.lock(owner.formId());
        StepRow step = requireError(stepId);
        audit.record(me.id(), AuditAction.PROGRAM_RETRIED, target(form), null, Map.of("step", step.name()), null);
        startProgram(form, step);
    }

    /** 由管理員代為判定異常的程式關卡。 */
    @Transactional
    public void resolve(long stepId, ProgramResult result, String reason, CurrentUser me) {
        Owner owner = requireFound(mapper.findStepOwner(stepId), "關卡");
        FormInfo form = forms.lock(owner.formId());
        StepRow step = requireError(stepId);
        if (isApplicant(form, me.id())) {
            throw ApiException.forbidden("self_approval", "不能判定自己申請的單據，請由其他管理員處理");
        }
        if (result == ProgramResult.ADD_APPROVAL && !hasAddedStep(step)) {
            throw ApiException.invalid("result", "no_added_step", "後面沒有以「程式要求加簽」為條件的關卡");
        }
        List<CallRow> calls = mapper.findCalls(stepId);
        mapper.resolveCall(calls.get(calls.size() - 1).id(), result, me.id(), reason.strip());
        audit.record(me.id(), AuditAction.PROGRAM_RESOLVED, target(form), null, Map.of("step", step.name(), "result", result.label()),
                reason.strip());
        apply(form, step, result, reason.strip(), me.id(), null);
    }

    private void apply(FormInfo form, StepRow step, ProgramResult result, String message, Long actorId, String problem) {
        if (problem == null && result == ProgramResult.ADD_APPROVAL && !hasAddedStep(step)) {
            problem = "程式要求加簽，但後面沒有以此為條件的關卡";
        }
        if (problem != null) {
            markError(form, step, problem);
            return;
        }
        switch (result) {
            case PASS, ADD_APPROVAL -> {
                mapper.updateStep(step.id(), StepStatus.PASSED, null);
                advance(form, step.instanceId(), step.stepNo(), actorId);
            }
            default -> stop(form, step.instanceId(), result == ProgramResult.RETURN, actorId,
                    "「" + step.name() + "」" + result.label() + (message == null ? "，程式沒有提供說明" : "：" + message));
        }
    }

    private boolean hasAddedStep(StepRow step) {
        return mapper.findSteps(step.instanceId()).stream().anyMatch(s -> s.stepNo() > step.stepNo() && s.kind() == StepKind.MANUAL
                && rules(s).stream().anyMatch(r -> r.source() == Source.ADD_APPROVAL && r.step().equals(step.stepKey())));
    }

    /** 後續條件需要的回傳值都必須存在且類型正確，否則無法判斷是否加簽。 */
    private String missingOutput(StepRow step, ObjectNode output) {
        Set<String> needed = new LinkedHashSet<>();
        mapper.findSteps(step.instanceId()).stream().filter(s -> s.stepNo() > step.stepNo()).flatMap(s -> rules(s).stream())
                .filter(r -> r.source() == Source.OUTPUT && r.step().equals(step.stepKey())).forEach(r -> needed.add(r.key()));
        List<ProgramOutput> declared = options.program(step.handlerCode(), step.endpointId()).outputs();
        for (String key : needed) {
            ProgramOutput o = declared.stream().filter(d -> d.key().equals(key)).findFirst().orElse(null);
            if (o == null ? !output.has(key) : !o.accepts(output.get(key))) {
                return "程式沒有回傳後續關卡需要的「" + (o == null ? key : o.label()) + "」，或格式不正確";
            }
        }
        return null;
    }

    private List<Rule> rules(StepRow s) {
        return s.condition() == null ? List.of() : json.treeToValue(s.condition(), Condition.class).rules();
    }

    private void startProgram(FormInfo form, StepRow step) {
        mapper.updateStep(step.id(), StepStatus.ACTIVE, null);
        UUID callId = UUID.randomUUID();
        ObjectNode request = json.createObjectNode();
        request.put("callId", callId.toString());
        request.put("callbackPath", "/api/program-callbacks/" + callId);
        request.put("step", step.name());
        request.put("formNumber", form.formNumber());
        request.put("formType", form.typeCode());
        request.put("title", form.title());
        request.put("team", form.teamLabel());
        request.set("attributes", json.valueToTree(forms.describe(form)));
        request.set("items", json.valueToTree(options.items(form.typeCode(), form.id())));
        mapper.insertCall(step.id(), callId, request);
    }

    private void markError(FormInfo form, StepRow step, String error) {
        mapper.updateStep(step.id(), StepStatus.ERROR, error);
        notifications.send(holders.find(Permission.SETTING_WORKFLOW), NotificationType.PROGRAM_FAILED, "FORM", form.id(),
                errorMessage(form, step, error));
    }

    private static String errorMessage(FormInfo form, StepRow step, String error) {
        return form.formNumber() + " 的「" + step.name() + "」發生異常：" + error;
    }

    // ---- 推進 ----

    /** 依序判斷後面的關卡，停在第一個符合條件的關卡；全部完成時核准單據。actorId 為空代表由系統推進。 */
    private void advance(FormInfo form, long instanceId, int after, Long actorId) {
        List<StepRow> steps = mapper.findSteps(instanceId);
        Conditions.Context context = context(form, steps);
        for (StepRow s : steps) {
            if (s.stepNo() <= after) {
                continue;
            }
            String unmet = Conditions.unmetReason(s.condition() == null ? null : json.treeToValue(s.condition(), Condition.class), context);
            if (unmet != null) {
                mapper.updateStep(s.id(), StepStatus.SKIPPED, unmet);
                mapper.cancelTasksOfStep(s.id());
                context.programs().computeIfPresent(s.stepKey(), (k, o) -> new Outcome(o.name(), false, null, null));
                continue;
            }
            mapper.updateCurrentStep(instanceId, s.stepNo());
            if (s.kind() == StepKind.PROGRAM) {
                startProgram(form, s);
            } else {
                mapper.updateStep(s.id(), StepStatus.ACTIVE, null);
                mapper.activateTasks(s.id());
                notifyPending(form, s, mapper.findTasks(s.id()).stream().filter(t -> t.status() == TaskStatus.PENDING)
                        .map(TaskRow::assigneeId).toList());
            }
            return;
        }
        finish(form, mapper.findOpenRound(form.id()), actorId);
    }

    /** 還有固定步驟尚未確認時維持簽核中，否則核准單據。 */
    private void finish(FormInfo form, Round round, Long actorId) {
        FinalConfirmation confirmation = confirmation(form.typeCode());
        if (confirmation != null && confirmation.prepare(form, round.roundNo())) {
            return;
        }
        mapper.finishRound(round.id(), RoundStatus.APPROVED);
        lifecycle.fire(form.id(), FormEvent.APPROVE, null, actorId, null);
        notifications.send(List.of(form.ownerId()), NotificationType.FORM_APPROVED, "FORM", form.id(),
                form.formNumber() + " " + form.title() + "：" + forms.get(form.id()).stateLabel());
    }

    private FinalConfirmation confirmation(String typeCode) {
        return confirmations.stream().filter(c -> c.supports(typeCode)).findFirst().orElse(null);
    }

    // ---- 固定步驟 ----

    @Override
    public Integer openRound(long formId) {
        Round round = mapper.findOpenRound(formId);
        return round == null ? null : round.roundNo();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmed(long formId, long actorId) {
        finish(forms.get(formId), mapper.findOpenRound(formId), actorId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnToApplicant(long formId, long actorId, String reason) {
        stop(forms.get(formId), mapper.findOpenRound(formId).id(), true, actorId, reason);
    }

    private Conditions.Context context(FormInfo form, List<StepRow> steps) {
        Map<String, Outcome> programs = new HashMap<>();
        for (StepRow s : steps) {
            if (s.kind() == StepKind.PROGRAM) {
                List<CallRow> calls = mapper.findCalls(s.id());
                CallRow last = calls.isEmpty() ? null : calls.get(calls.size() - 1);
                programs.put(s.stepKey(), new Outcome(s.name(), s.status() != StepStatus.SKIPPED, last == null ? null : last.result(),
                        last == null || last.resolvedByName() != null ? null : last.output()));
            }
        }
        Map<String, String> labels = new HashMap<>();
        options.facts(form.typeCode()).forEach((Fact f) -> labels.put(f.key(), f.label()));
        return new Conditions.Context(form, programs, key -> options.test(form.typeCode(), form.id(), key),
                key -> labels.getOrDefault(key, key));
    }

    /** 退回到草稿，或否決。 */
    private void stop(FormInfo form, long instanceId, boolean returned, Long actorId, String reason) {
        close(form.id(), instanceId, returned ? RoundStatus.RETURNED : RoundStatus.REJECTED);
        lifecycle.fire(form.id(), returned ? FormEvent.RETURN : FormEvent.REJECT, null, actorId, reason);
        notifications.send(List.of(form.ownerId()), returned ? NotificationType.FORM_RETURNED : NotificationType.FORM_REJECTED, "FORM",
                form.id(), form.formNumber() + " " + form.title() + (returned ? " 已退回：" : " 已否決：") + reason);
    }

    private void close(long formId, long instanceId, RoundStatus status) {
        confirmations.forEach(c -> c.cancel(formId));
        mapper.stopSteps(instanceId);
        mapper.cancelTasks(instanceId);
        mapper.expireCalls(instanceId);
        mapper.finishRound(instanceId, status);
    }

    /** 通知簽核人與目前的代理人；代理人若是申請人則不能代簽，因此不通知。 */
    private void notifyPending(FormInfo form, StepRow step, List<Long> assignees) {
        Set<Long> recipients = new LinkedHashSet<>(assignees);
        recipients.addAll(delegations.delegatesOf(assignees));
        recipients.removeIf(u -> isApplicant(form, u));
        notifications.send(recipients, NotificationType.APPROVAL_PENDING, "FORM", form.id(),
                form.formNumber() + " " + form.title() + " 等待「" + step.name() + "」簽核");
    }

    // ---- 檢查 ----

    /** 目前的申請人，以及移交前實際送簽的人。 */
    @Override
    public boolean isApplicant(FormInfo form, long userId) {
        Round round = mapper.findOpenRound(form.id());
        return form.ownerId() == userId || round != null && round.applicantId() == userId;
    }

    private CallRow lockCall(long callId) {
        forms.lock(mapper.findCallOwner(callId).formId());
        return mapper.findCall(callId);
    }

    private StepRow requireError(long stepId) {
        StepRow step = mapper.findStep(stepId);
        if (step.status() != StepStatus.ERROR) {
            throw ApiException.conflict("not_error", "這個關卡沒有異常，請重新整理");
        }
        return step;
    }

    private static <T> T requireFound(T value, String what) {
        if (value == null) {
            throw ApiException.notFound(what);
        }
        return value;
    }

    private static void requireOwner(FormInfo form, CurrentUser me) {
        if (form.ownerId() != me.id()) {
            throw ApiException.forbidden("not_owner", "只有申請人 " + form.ownerName() + " 可以執行這個操作");
        }
    }

    private static AuditService.Target target(FormInfo form) {
        return new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber());
    }
}
