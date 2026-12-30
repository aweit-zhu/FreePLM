package com.freeplm.change;

import com.freeplm.notification.ReminderSource;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 超過處理天數的 BOM 採用確認，提醒確認人與目前的代理人。 */
@Component
class AdoptionReminders implements ReminderSource {

    private final AdoptionMapper mapper;
    private final int dueDays;

    AdoptionReminders(AdoptionMapper mapper, @Value("${freeplm.adoption.due-days}") int dueDays) {
        this.mapper = mapper;
        this.dueDays = dueDays;
    }

    @Override
    public List<Reminder> findOverdue(LocalDate today) {
        return mapper.findOverdue(today, dueDays).stream().map(t -> new Reminder("ADOPTION:" + t.formId() + ":" + t.assigneeId(), t.userId(),
                t.formId(), t.formNumber() + " " + t.title() + " 的 BOM 採用確認已逾期，處理期限為 " + t.dueDate())).toList();
    }
}
