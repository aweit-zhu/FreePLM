package com.freeplm.ecn;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.Texts;
import com.freeplm.ecn.EcnMapper.EcrRef;
import com.freeplm.ecn.EcnMapper.Suggestion;
import com.freeplm.ecn.EcnMapper.Task;
import com.freeplm.ecr.EcrLinks;
import com.freeplm.form.FormDrafts;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormLifecycle;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.StateCategory;
import com.freeplm.impact.ImpactService;
import com.freeplm.impact.ImpactService.Impact;
import com.freeplm.lifecycle.TeamSubject;
import java.time.LocalDate;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ECN 的來源 ECR、執行項目與結案。受影響項目、檢查與發行由 change 模組處理。 */
@Service
class EcnService {

    record TaskView(Task task, boolean canComplete) {
    }

    /**
     * canEdit 為可以增減 ECR，canPlan 為可以增減執行項目，canClose 為有權結案。
     * suggestions 為 ECR 中尚未加入的項目，只在草稿列出。
     */
    record EcnView(boolean canEdit, boolean canPlan, boolean canClose, List<EcrRef> ecrs, List<Suggestion> suggestions,
            Impact impact, List<TaskView> tasks) {
    }

    record TaskInput(String description, long assigneeId, LocalDate dueDate) {
    }

    private final EcnMapper mapper;
    private final EcrLinks links;
    private final FormDrafts drafts;
    private final FormReader forms;
    private final FormLifecycle lifecycle;
    private final ImpactService impact;
    private final AuditService audit;
    private final NotificationService notifications;

    EcnService(EcnMapper mapper, EcrLinks links, FormDrafts drafts, FormReader forms, FormLifecycle lifecycle, ImpactService impact,
            AuditService audit, NotificationService notifications) {
        this.mapper = mapper;
        this.links = links;
        this.drafts = drafts;
        this.forms = forms;
        this.lifecycle = lifecycle;
        this.impact = impact;
        this.audit = audit;
        this.notifications = notifications;
    }

    @Transactional(readOnly = true)
    public EcnView view(long formId, CurrentUser me) {
        FormInfo form = requireEcn(forms.get(formId));
        boolean owner = form.ownerId() == me.id();
        boolean draft = form.category() == StateCategory.DRAFT;
        boolean released = form.category() == StateCategory.IN_PROGRESS;
        return new EcnView(owner && draft, owner && (draft || released), released && (owner || me.has(Permission.ECN_CLOSE)),
                mapper.findEcrs(formId), draft ? mapper.findSuggestions(formId) : List.of(), impact.find(formId),
                mapper.findTasks(formId).stream()
                        .map(t -> new TaskView(t, released && t.completedAt() == null && t.assigneeId() == me.id())).toList());
    }

    // ---- 來源 ECR ----

    @Transactional(readOnly = true)
    public List<EcrRef> candidates(String keyword) {
        return mapper.findCandidates(Texts.orEmpty(keyword));
    }

    /** 由已核准的 ECR 建立 ECN，並納入該 ECR。回傳單據的 id。 */
    @Transactional
    public long create(long ecrId, String title, TeamSubject team, Map<String, String> attributes, CurrentUser me) {
        long formId = drafts.create(EcnExtension.TYPE, title, team, attributes, me);
        include(formId, ecrId, me);
        return formId;
    }

    @Transactional
    public EcnView include(long formId, long ecrId, CurrentUser me) {
        FormInfo form = requireDraft(formId, me);
        return record(form, me, () -> links.include(ecrId, formId, me.id()));
    }

    /** 已加入的受影響項目保留，由申請人決定是否移除。 */
    @Transactional
    public EcnView exclude(long formId, long ecrId, CurrentUser me) {
        FormInfo form = requireDraft(formId, me);
        if (mapper.findEcrs(formId).stream().noneMatch(e -> e.id() == ecrId)) {
            throw ApiException.notFound("來源 ECR");
        }
        return record(form, me, () -> links.release(ecrId, me.id()));
    }

    // ---- 執行項目 ----

    @Transactional
    public EcnView addTask(long formId, TaskInput input, CurrentUser me) {
        FormInfo form = requirePlannable(formId, me);
        requireAssignee(input);
        notifyAssigned(form, input);
        return record(form, me, () -> mapper.insertTask(formId, input.description().strip(), input.assigneeId(), input.dueDate()));
    }

    @Transactional
    public EcnView updateTask(long formId, long taskId, TaskInput input, CurrentUser me) {
        FormInfo form = requirePlannable(formId, me);
        Task task = requireOpen(formId, taskId);
        if (task.assigneeId() != input.assigneeId()) {
            requireAssignee(input);
            notifyAssigned(form, input);
        }
        return record(form, me, () -> mapper.updateTask(taskId, input.description().strip(), input.assigneeId(), input.dueDate()));
    }

    @Transactional
    public EcnView deleteTask(long formId, long taskId, CurrentUser me) {
        FormInfo form = requirePlannable(formId, me);
        requireOpen(formId, taskId);
        return record(form, me, () -> mapper.deleteTask(taskId));
    }

    @Transactional
    public EcnView completeTask(long formId, long taskId, String result, CurrentUser me) {
        FormInfo form = requireEcn(forms.lock(formId));
        Task task = requireOpen(formId, taskId);
        if (task.assigneeId() != me.id()) {
            throw ApiException.forbidden("not_assignee", "只有負責人 " + task.assigneeName() + " 可以標示完成");
        }
        if (form.category() != StateCategory.IN_PROGRESS) {
            throw ApiException.conflict("not_released", "ECN 發行後才能標示完成，目前為「" + form.stateLabel() + "」");
        }
        return record(form, me, () -> mapper.completeTask(taskId, result.strip()));
    }

    /** 發行時通知各負責人。申請人自行安排的項目由核准通知告知，不另外通知。 */
    void notifyAssignees(long formId) {
        FormInfo form = forms.get(formId);
        mapper.findTasks(formId).stream().filter(t -> t.completedAt() == null && t.assigneeId() != form.ownerId())
                .collect(Collectors.groupingBy(Task::assigneeId, LinkedHashMap::new, Collectors.toList()))
                .forEach((assignee, tasks) -> notifications.send(List.of(assignee), NotificationType.TASK_ASSIGNED, "FORM", formId,
                        form.formNumber() + " 已發行，請完成你負責的執行項目：" + tasks.stream()
                                .map(t -> t.description() + "（期限 " + t.dueDate() + "）").collect(Collectors.joining("、"))));
    }

    /** 發行前的執行項目可能還會調整，發行時才通知。 */
    private void notifyAssigned(FormInfo form, TaskInput input) {
        if (form.category() == StateCategory.IN_PROGRESS && input.assigneeId() != form.ownerId()) {
            notifications.send(List.of(input.assigneeId()), NotificationType.TASK_ASSIGNED, "FORM", form.id(),
                    form.formNumber() + " 指派執行項目給你：" + input.description().strip() + "（期限 " + input.dueDate() + "）");
        }
    }

    /** 未完成的執行項目由 {@link EcnExtension#onClosed} 檢查。 */
    @Transactional
    public void close(long formId, CurrentUser me) {
        FormInfo form = requireEcn(forms.lock(formId));
        if (form.ownerId() != me.id() && !me.has(Permission.ECN_CLOSE)) {
            throw ApiException.forbidden("not_allowed", "只有申請人 " + form.ownerName() + " 或文管可以結案");
        }
        lifecycle.fire(formId, FormEvent.SYSTEM, "CLOSED", me.id(), null);
    }

    // ---- 共用 ----

    private EcnView record(FormInfo form, CurrentUser me, Runnable change) {
        Map<String, Object> before = snapshot(form.id());
        change.run();
        audit.recordUpdate(me.id(), new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber()), before,
                snapshot(form.id()));
        return view(form.id(), me);
    }

    private Map<String, Object> snapshot(long formId) {
        return Map.of("sourceEcrs", mapper.findEcrs(formId).stream().map(e -> e.formNumber() + " " + e.title()).toList(),
                "tasks", mapper.findTasks(formId).stream().map(t -> t.description() + "（" + t.assigneeName() + "，期限 " + t.dueDate()
                        + (t.completedAt() == null ? "" : "，已完成：" + t.result()) + "）").toList());
    }

    private void requireAssignee(TaskInput input) {
        if (!mapper.isActiveUser(input.assigneeId())) {
            throw ApiException.invalid("assigneeId", "user_unavailable", "這位人員不存在或已停用");
        }
    }

    private Task requireOpen(long formId, long taskId) {
        Task task = mapper.findTasks(formId).stream().filter(t -> t.id() == taskId).findFirst()
                .orElseThrow(() -> ApiException.notFound("執行項目"));
        if (task.completedAt() != null) {
            throw ApiException.conflict("task_completed", "已完成的執行項目不能修改");
        }
        return task;
    }

    private FormInfo requireDraft(long formId, CurrentUser me) {
        FormInfo form = requireOwned(formId, me);
        if (form.category() != StateCategory.DRAFT) {
            throw notEditable(form);
        }
        return form;
    }

    private FormInfo requirePlannable(long formId, CurrentUser me) {
        FormInfo form = requireOwned(formId, me);
        if (form.category() != StateCategory.DRAFT && form.category() != StateCategory.IN_PROGRESS) {
            throw notEditable(form);
        }
        return form;
    }

    private FormInfo requireOwned(long formId, CurrentUser me) {
        FormInfo form = requireEcn(forms.lock(formId));
        if (form.ownerId() != me.id()) {
            throw ApiException.forbidden("not_owner", "只有申請人 " + form.ownerName() + " 可以執行這個操作");
        }
        return form;
    }

    private static ApiException notEditable(FormInfo form) {
        return ApiException.conflict("not_editable", "「" + form.stateLabel() + "」的 ECN 不能修改"
                + (form.category() == StateCategory.IN_REVIEW ? "，可以先撤回" : ""));
    }

    private static FormInfo requireEcn(FormInfo form) {
        if (!form.typeCode().equals(EcnExtension.TYPE)) {
            throw ApiException.notFound("ECN");
        }
        return form;
    }
}
