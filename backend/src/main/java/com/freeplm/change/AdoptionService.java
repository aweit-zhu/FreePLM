package com.freeplm.change;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.approval.ApprovalProgress;
import com.freeplm.approval.DelegationService;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.change.AdoptionMapper.Confirm;
import com.freeplm.change.AdoptionMapper.PendingRow;
import com.freeplm.change.AdoptionMapper.Result;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.Texts;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 處理 BOM 採用確認：同意、不同意與改派。同一人在一張單據的多份 BOM 合併處理。 */
@Service
class AdoptionService {

    /** 登入者可以處理的待辦。delegator 為被代理人，自己的待辦為 null。 */
    record Pending(long assigneeId, String delegator, int boms) {
    }

    record AdoptionView(List<Pending> tasks, boolean canReassign, List<Confirm> confirms) {
    }

    private final AdoptionMapper mapper;
    private final AdoptionConfirmation confirmation;
    private final ApprovalProgress progress;
    private final DelegationService delegations;
    private final FormReader forms;
    private final AuditService audit;
    private final int dueDays;

    AdoptionService(AdoptionMapper mapper, AdoptionConfirmation confirmation, ApprovalProgress progress, DelegationService delegations,
            FormReader forms, AuditService audit, @Value("${freeplm.adoption.due-days}") int dueDays) {
        this.mapper = mapper;
        this.confirmation = confirmation;
        this.progress = progress;
        this.delegations = delegations;
        this.forms = forms;
        this.audit = audit;
        this.dueDays = dueDays;
    }

    @Transactional(readOnly = true)
    public List<PendingRow> inbox(CurrentUser me) {
        return mapper.findPending(me.id(), BusinessDate.today(), dueDays);
    }

    @Transactional(readOnly = true)
    public AdoptionView view(long formId, CurrentUser me) {
        forms.get(formId);
        List<Confirm> confirms = mapper.findByForm(formId);
        return new AdoptionView(inbox(me).stream().filter(p -> p.formId() == formId)
                .map(p -> new Pending(p.assigneeId(), p.assigneeId() == me.id() ? null : p.assigneeName(), p.boms())).toList(),
                me.has(Permission.SETTING_WORKFLOW) && confirms.stream().anyMatch(c -> c.result() == Result.PENDING), confirms);
    }

    /** 全部同意後發行；不同意時單據退回申請人。 */
    @Transactional
    public void decide(long formId, long assigneeId, boolean agree, String comment, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        requirePending(formId, assigneeId);
        if (assigneeId != me.id() && !delegations.active(me.id(), assigneeId)) {
            throw ApiException.forbidden("not_assignee", "你不是這些 BOM 的確認人，或代理期間已經結束");
        }
        if (progress.isApplicant(form, me.id())) {
            throw ApiException.forbidden("self_approval", "不能確認自己申請的單據，包含以代理人身分確認");
        }
        String text = Texts.orEmpty(comment);
        if (!agree && text.isEmpty()) {
            throw ApiException.invalid("comment", "comment_required", "不同意時必須填寫原因");
        }
        mapper.decide(formId, assigneeId, agree ? Result.AGREED : Result.DISAGREED, me.id(), text);
        if (agree) {
            progress.confirmed(formId, me.id());
        } else {
            progress.returnToApplicant(formId, me.id(), "BOM 不採用新版，" + text);
        }
    }

    @Transactional
    public void reassign(long formId, long assigneeId, long userId, String reason, CurrentUser me) {
        FormInfo form = forms.lock(formId);
        List<Confirm> pending = requirePending(formId, assigneeId);
        String name = mapper.findActiveName(userId);
        if (name == null) {
            throw ApiException.invalid("userId", "user_unavailable", "這位人員不存在或已停用");
        }
        if (progress.isApplicant(form, userId)) {
            throw ApiException.invalid("userId", "self_approval", "不能改派給單據的申請人");
        }
        if (userId == assigneeId) {
            throw ApiException.invalid("userId", "duplicate_assignee", name + " 已經是確認人");
        }
        mapper.decide(formId, assigneeId, Result.REASSIGNED, me.id(), reason.strip());
        pending.forEach(c -> mapper.insertReassigned(c.id(), userId));
        audit.record(me.id(), AuditAction.ADOPTION_REASSIGNED, new AuditService.Target(AuditSubject.FORM, formId, form.formNumber()),
                Map.of("assignee", pending.get(0).assigneeName()), Map.of("assignee", name), reason.strip());
        confirmation.notify(form, List.of(userId));
    }

    private List<Confirm> requirePending(long formId, long assigneeId) {
        List<Confirm> pending = mapper.findByForm(formId).stream()
                .filter(c -> c.assigneeId() == assigneeId && c.result() == Result.PENDING).toList();
        if (pending.isEmpty()) {
            throw ApiException.conflict("task_closed", "這些 BOM 已經確認或取消，請重新整理");
        }
        return pending;
    }
}
