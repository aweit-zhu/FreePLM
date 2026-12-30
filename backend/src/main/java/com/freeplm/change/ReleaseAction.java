package com.freeplm.change;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.ChangeForm;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.form.FormActionHandler;
import com.freeplm.version.VersionService;
import java.time.LocalDate;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** 核准後的發行。與簽核結果在同一交易，任何一項失敗時全部不生效。 */
@Component
class ReleaseAction implements FormActionHandler {

    static final String CODE = "RELEASE";

    private final ChangeMapper mapper;
    private final ReleaseLocks locks;
    private final ReleaseValidator validator;
    private final VersionService versions;
    private final AuditService audit;
    private final TeamService teams;
    private final NotificationService notifications;

    ReleaseAction(ChangeMapper mapper, ReleaseLocks locks, ReleaseValidator validator, VersionService versions,
            AuditService audit, TeamService teams, NotificationService notifications) {
        this.mapper = mapper;
        this.locks = locks;
        this.validator = validator;
        this.versions = versions;
        this.audit = audit;
        this.teams = teams;
        this.notifications = notifications;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String label() {
        return "發行、改版與停用受影響項目";
    }

    @Override
    public boolean supports(String typeCode) {
        return ChangeType.of(typeCode) != null;
    }

    @Override
    public void run(FormContext context) {
        locks.acquire();
        ChangeForm form = mapper.findForm(context.formId());
        List<Item> items = mapper.findItems(form.id());
        LocalDate date = ReleaseValidator.effectiveDate(form);
        List<FieldError> problems = validator.check(form.type(), items, date, false);
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "release_failed", "目前不符合發行條件，沒有任何項目被發行", problems);
        }
        for (Item i : items) {
            if (i.action() == Action.OBSOLETE) {
                versions.obsolete(i.kind(), i.subjectId(), date, form.id(), form.formNumber(), context.actorId());
            } else {
                versions.release(i.kind(), i.revisionId(), date, form.id(), form.formNumber(), form.description(),
                        context.actorId());
            }
        }
        mapper.markReleased(form.id(), date);
        mapper.deactivateItems(form.id());
        audit.record(context.actorId(), AuditAction.RELEASED, ChangeService.target(form), null,
                Map.of("changeItems", items.stream().map(ChangeService::describe).toList(), "effectiveFrom", date.toString()), null);
        notifyTeam(form, items, date);
    }

    /** 申請人由核准通知得知結果，不重複通知。 */
    private void notifyTeam(ChangeForm form, List<Item> items, LocalDate date) {
        Set<Long> recipients = new HashSet<>(teams.activeMembers(new TeamSubject(form.productId(), form.projectId())));
        recipients.remove(form.ownerId());
        notifications.send(recipients, NotificationType.FORM_RELEASED, "FORM", form.id(), form.formNumber() + " 已發行，" + date
                + " 起生效：" + ChangeService.describe(items.get(0)) + (items.size() > 1 ? "等 " + items.size() + " 項" : ""));
    }
}
