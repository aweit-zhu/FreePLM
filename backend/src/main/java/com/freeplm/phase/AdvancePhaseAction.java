package com.freeplm.phase;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.form.FormActionHandler;
import com.freeplm.lifecycle.LifecycleService;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamSubject.Kind;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import com.freeplm.phase.PhaseMapper.ReviewRow;
import com.freeplm.phase.PhaseMapper.SubjectRow;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 核准後將產品或專案推進到目標階段。與簽核結果在同一交易，檢查未通過時核准不成立。 */
@Component
class AdvancePhaseAction implements FormActionHandler {

    private static final String CLOSED = "CLOSED";

    private final PhaseMapper mapper;
    private final PhaseGates gates;
    private final PhaseReviewExtension reviews;
    private final TransactionLock locks;
    private final LifecycleService lifecycle;
    private final TeamService teams;
    private final NotificationService notifications;
    private final AuditService audit;

    AdvancePhaseAction(PhaseMapper mapper, PhaseGates gates, PhaseReviewExtension reviews, TransactionLock locks,
            LifecycleService lifecycle, TeamService teams, NotificationService notifications, AuditService audit) {
        this.mapper = mapper;
        this.gates = gates;
        this.reviews = reviews;
        this.locks = locks;
        this.lifecycle = lifecycle;
        this.teams = teams;
        this.notifications = notifications;
        this.audit = audit;
    }

    @Override
    public String code() {
        return "ADVANCE_PHASE";
    }

    @Override
    public String label() {
        return "推進到目標階段";
    }

    @Override
    public boolean supports(String typeCode) {
        return PhaseReviewExtension.TYPE.equals(typeCode);
    }

    /** 與發行使用相同的鎖：發行以當時的階段判斷是否必須走 EC，兩者不能同時進行。 */
    @Override
    public void run(FormContext context) {
        locks.exclusive(Scope.PART_IDENTITY);
        locks.exclusive(Scope.BOM_STRUCTURE);
        ReviewRow review = mapper.find(context.formId());
        TeamSubject subject = review.subject();
        SubjectRow current = mapper.lockSubject(subject);
        if (current.phaseId() != review.fromPhaseId()) {
            throw ApiException.conflict("phase_changed", current.code() + " 已不在「" + review.fromLabel() + "」階段，請退回後重新建立審查單");
        }
        List<FieldError> problems = PhaseGates.problems(review, gates.run(review));
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "phase_check_failed", "目前不符合進入「" + review.toLabel() + "」的條件，階段沒有改變",
                    problems);
        }
        reviews.saveResults(review.formId());
        mapper.close(review.formId());
        lifecycle.advance(subject, review.toPhaseId(), CLOSED.equals(review.toCategory()), review.formId(), context.actorId());
        audit.record(context.actorId(), AuditAction.UPDATE,
                new AuditService.Target(subject.kind() == Kind.PRODUCT ? AuditSubject.PRODUCT : AuditSubject.PROJECT, subject.id(), current.code()),
                Map.of("phase", review.fromLabel()), Map.of("phase", review.toLabel()), review.formNumber());
        notifications.send(teams.activeMembers(subject), NotificationType.PHASE_CHANGED, subject.kind().name(), subject.id(),
                current.code() + " " + current.name() + " 已" + (review.backward() ? "退回" : "進入") + "「" + review.toLabel() + "」階段（"
                        + review.formNumber() + "）");
    }
}
