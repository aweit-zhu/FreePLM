package com.freeplm.ecn;

import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import com.freeplm.notification.ReminderSource;
import com.freeplm.dashboard.WorkSource;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/** 回報人員尚未完成的 ECN 執行項目，用於停用帳號與離開團隊前的檢查，以及個人待辦與逾期提醒。 */
@Component
class EcnWork implements UnfinishedWorkProvider, TeamWorkProvider, ReminderSource, WorkSource {

    private final EcnMapper mapper;

    EcnWork(EcnMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<UnfinishedWork> findByUser(long userId) {
        return find(userId, null);
    }

    @Override
    public List<UnfinishedWork> findByMember(long userId, TeamSubject team) {
        return find(userId, team);
    }

    @Override
    public List<WorkItem> findWork(long userId, LocalDate today) {
        return mapper.findAssigned(userId).stream().map(t -> new WorkItem(Kind.TASK, "FORM", t.formId(), t.formNumber(), t.title(),
                t.description(), t.dueDate(), today.isAfter(t.dueDate()), t.createdAt())).toList();
    }

    @Override
    public List<Reminder> findOverdue(LocalDate today) {
        return mapper.findOverdue(today).stream().map(t -> new Reminder("TASK:" + t.taskId(), t.assigneeId(), t.formId(),
                t.formNumber() + " 的執行項目「" + t.description() + "」已逾期，期限為 " + t.dueDate())).toList();
    }

    private List<UnfinishedWork> find(long userId, TeamSubject team) {
        return mapper.findWork(userId, team).stream()
                .map(w -> new UnfinishedWork("執行項目", w.formNumber() + " " + w.description())).toList();
    }
}
