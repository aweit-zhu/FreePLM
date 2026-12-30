package com.freeplm.change;

import com.freeplm.approval.DelegationService;
import com.freeplm.approval.FinalConfirmation;
import com.freeplm.change.AdoptionMapper.Confirm;
import com.freeplm.change.AdoptionMapper.Result;
import com.freeplm.change.AdoptionMapper.Usage;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 零件改版在發行前，由使用它的 BOM 的申請人確認採用新版。 */
@Component
class AdoptionConfirmation implements FinalConfirmation {

    private final AdoptionMapper mapper;
    private final ReleaseLocks locks;
    private final DelegationService delegations;
    private final NotificationService notifications;

    AdoptionConfirmation(AdoptionMapper mapper, ReleaseLocks locks, DelegationService delegations, NotificationService notifications) {
        this.mapper = mapper;
        this.locks = locks;
        this.delegations = delegations;
        this.notifications = notifications;
    }

    @Override
    public boolean supports(String typeCode) {
        return ChangeType.of(typeCode) != null;
    }

    /** 每次都依目前的使用關係重新計算，因此確認期間新增的使用處也會加入。鎖定後到發行之間不會再有其他 BOM 發行。 */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean prepare(FormInfo form, int roundNo) {
        locks.acquire();
        List<Confirm> existing = mapper.findByForm(form.id()).stream().filter(c -> c.roundNo() == roundNo).toList();
        Set<Long> added = new LinkedHashSet<>();
        for (Usage u : mapper.findUsages(form.id(), BusinessDate.today())) {
            if (existing.stream().anyMatch(c -> c.partId() == u.partId() && c.bomId() == u.bomId())) {
                continue;
            }
            if (u.ownerId() != null && u.ownerId() == form.ownerId()) {
                mapper.insert(form.id(), roundNo, u, form.ownerId(), Result.AGREED);
            } else {
                long assignee = assignee(form, u);
                mapper.insert(form.id(), roundNo, u, assignee, Result.PENDING);
                added.add(assignee);
            }
        }
        notify(form, added);
        return !added.isEmpty() || existing.stream().anyMatch(c -> c.result() == Result.PENDING);
    }

    /** 依序為 BOM 最近一次的申請人、適用產品的產品經理、單據負責團隊的研發主管。申請人不能確認自己的單據。 */
    private long assignee(FormInfo form, Usage u) {
        List<Long> candidates = new ArrayList<>();
        if (u.ownerId() != null && mapper.canConfirm(u.bomId(), u.ownerId())) {
            candidates.add(u.ownerId());
        }
        candidates.addAll(mapper.findProductManagers(u.bomId()));
        candidates.addAll(mapper.findLeads(form.team()));
        return candidates.stream().filter(id -> id != form.ownerId()).findFirst().orElseThrow(() -> ApiException.conflict(
                "no_adoption_assignee", "找不到可以確認 BOM 採用的人員，請先在 " + form.teamLabel() + " 團隊加入申請人以外的研發主管"));
    }

    void notify(FormInfo form, Collection<Long> assignees) {
        Set<Long> recipients = new HashSet<>(assignees);
        recipients.addAll(delegations.delegatesOf(assignees));
        recipients.remove(form.ownerId());
        notifications.send(recipients, NotificationType.ADOPTION_PENDING, "FORM", form.id(),
                form.formNumber() + " " + form.title() + " 等待你確認 BOM 是否採用新版零件");
    }

    @Override
    public void cancel(long formId) {
        mapper.cancel(formId);
    }

    @Override
    public boolean hasPending(long formId, long userId) {
        return mapper.hasPending(formId, userId);
    }
}
