package com.freeplm.approval;

import com.freeplm.notification.ReminderSource;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/** 超過關卡處理天數的待簽任務，提醒簽核人與目前的代理人。 */
@Component
class ApprovalReminders implements ReminderSource {

    private final ApprovalMapper mapper;

    ApprovalReminders(ApprovalMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<Reminder> findOverdue(LocalDate today) {
        return mapper.findOverdue(today).stream().map(t -> new Reminder("APPROVAL:" + t.taskId(), t.userId(), t.formId(),
                t.formNumber() + " " + t.title() + " 的「" + t.stepName() + "」已逾期，處理期限為 " + t.dueDate())).toList();
    }
}
