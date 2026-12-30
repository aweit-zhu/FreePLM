package com.freeplm.approval;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.approval.ApprovalMapper.CallRow;
import com.freeplm.approval.ApprovalMapper.CallStatus;
import com.freeplm.approval.ApprovalMapper.ErrorRow;
import com.freeplm.approval.ApprovalMapper.PendingRow;
import com.freeplm.approval.ApprovalMapper.Round;
import com.freeplm.approval.ApprovalMapper.RoundStatus;
import com.freeplm.approval.ApprovalMapper.StepRow;
import com.freeplm.approval.ApprovalMapper.StepStatus;
import com.freeplm.approval.ApprovalMapper.TaskRow;
import com.freeplm.approval.Flow.Mode;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.FlowOptions.Program;
import com.freeplm.common.BusinessDate;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.StateCategory;
import com.freeplm.integration.ProgramResult;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 待簽清單與簽核歷程。 */
@Service
class ApprovalQueries {

    /** delegator 為被代理人的姓名，自己的任務為 null。 */
    record PendingTask(long taskId, long formId, String formNumber, String title, String typeName, String ownerName, String stepName,
            String delegator, Instant startedAt, LocalDate dueDate, boolean overdue) {
    }

    /** programErrors 只提供給可以處理的管理員。 */
    record Inbox(List<PendingTask> tasks, List<ErrorRow> programErrors) {
    }

    record OutputView(String label, String value) {
    }

    record CallView(CallStatus status, ProgramResult result, String message, List<OutputView> outputs, int attempts, Instant createdAt,
            Instant respondedAt, String resolvedBy, String resolveReason, String lastError) {
    }

    /** note 為略過或異常的原因。 */
    record StepView(long id, int stepNo, String name, StepKind kind, Mode mode, String program, StepStatus status, String note,
            Instant startedAt, Instant finishedAt, LocalDate dueDate, boolean overdue, List<TaskRow> tasks, List<CallView> calls) {
    }

    record RoundView(int roundNo, RoundStatus status, String applicantName, Instant submittedAt, Instant finishedAt,
            List<StepView> steps) {
    }

    record MyTask(long id, String stepName, String delegator) {
    }

    /** tasks 為目前登入者可以處理的任務。 */
    record ApprovalView(boolean canSubmit, boolean canWithdraw, boolean canReassign, boolean canRetry, boolean canResolve,
            List<MyTask> tasks, List<RoundView> rounds) {
    }

    private final ApprovalMapper mapper;
    private final FormReader forms;
    private final FlowOptions options;

    ApprovalQueries(ApprovalMapper mapper, FormReader forms, FlowOptions options) {
        this.mapper = mapper;
        this.forms = forms;
        this.options = options;
    }

    @Transactional(readOnly = true)
    public Inbox inbox(CurrentUser me) {
        LocalDate today = BusinessDate.today();
        return new Inbox(mapper.findPending(me.id(), today).stream().map(t -> new PendingTask(t.taskId(), t.formId(), t.formNumber(),
                t.title(), t.typeName(), t.ownerName(), t.stepName(), delegator(t, me), t.startedAt(), t.dueDate(),
                today.isAfter(t.dueDate()))).toList(), me.has(Permission.SETTING_WORKFLOW) ? mapper.findErrors() : List.of());
    }

    @Transactional(readOnly = true)
    public ApprovalView view(long formId, CurrentUser me) {
        FormInfo form = forms.get(formId);
        boolean owner = form.ownerId() == me.id();
        List<Round> rounds = mapper.findRounds(formId);
        boolean open = !rounds.isEmpty() && rounds.get(0).status() == RoundStatus.IN_PROGRESS;
        boolean admin = open && me.has(Permission.SETTING_WORKFLOW);
        return new ApprovalView(owner && form.category() == StateCategory.DRAFT, owner && open, admin, admin,
                admin && !owner && rounds.get(0).applicantId() != me.id(),
                open ? mapper.findPending(me.id(), BusinessDate.today()).stream().filter(t -> t.formId() == formId)
                        .map(t -> new MyTask(t.taskId(), t.stepName(), delegator(t, me))).toList() : List.of(),
                rounds.stream().map(this::round).toList());
    }

    private static String delegator(PendingRow t, CurrentUser me) {
        return t.assigneeId() == me.id() ? null : t.assigneeName();
    }

    private RoundView round(Round r) {
        return new RoundView(r.roundNo(), r.status(), r.applicantName(), r.submittedAt(), r.finishedAt(),
                mapper.findSteps(r.id()).stream().map(this::step).toList());
    }

    private StepView step(StepRow s) {
        Program program = s.kind() == StepKind.PROGRAM ? options.program(s.handlerCode(), s.endpointId()) : null;
        LocalDate due = s.kind() == StepKind.PROGRAM || s.startedAt() == null ? null : BusinessDate.of(s.startedAt()).plusDays(s.dueDays());
        return new StepView(s.id(), s.stepNo(), s.name(), s.kind(), s.mode(),
                s.kind() == StepKind.MANUAL ? null : program == null ? s.handlerCode() : program.name(), s.status(), s.note(),
                s.startedAt(), s.finishedAt(), due, s.status() == StepStatus.ACTIVE && due != null && BusinessDate.today().isAfter(due),
                mapper.findTasks(s.id()), mapper.findCalls(s.id()).stream().map(c -> call(c, program)).toList());
    }

    private static CallView call(CallRow c, Program program) {
        List<OutputView> outputs = c.output() == null ? List.of() : c.output().propertyStream().map(e -> new OutputView(
                program == null ? e.getKey() : program.outputs().stream().filter(o -> o.key().equals(e.getKey()))
                        .map(o -> o.label()).findFirst().orElse(e.getKey()), e.getValue().asString())).toList();
        return new CallView(c.status(), c.result(), c.message(), outputs, c.attempts(), c.createdAt(), c.respondedAt(),
                c.resolvedByName(), c.resolveReason(), c.lastError());
    }
}
