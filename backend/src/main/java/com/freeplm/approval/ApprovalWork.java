package com.freeplm.approval;

import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import com.freeplm.dashboard.WorkSource;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/** 回報人員尚未完成的簽核任務，用於停用帳號與離開團隊前的檢查，以及個人待辦。 */
@Component
class ApprovalWork implements UnfinishedWorkProvider, TeamWorkProvider, WorkSource {

    private final ApprovalMapper mapper;

    ApprovalWork(ApprovalMapper mapper) {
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
        return mapper.findPending(userId, today).stream().map(t -> new WorkItem(Kind.APPROVAL, "FORM", t.formId(), t.formNumber(), t.title(),
                t.stepName() + (t.assigneeId() == userId ? "" : "（代 " + t.assigneeName() + "）"), t.dueDate(), today.isAfter(t.dueDate()),
                t.startedAt())).toList();
    }

    private List<UnfinishedWork> find(long userId, TeamSubject team) {
        return mapper.findWork(userId, team).stream()
                .map(w -> new UnfinishedWork("待簽任務", w.formNumber() + " " + w.title() + "（" + w.stepName() + "）")).toList();
    }
}
