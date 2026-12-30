package com.freeplm.change;

import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.dashboard.WorkSource;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import java.time.LocalDate;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 回報人員尚未完成的採用確認，用於停用帳號與離開團隊前的檢查，以及個人待辦。 */
@Component
class AdoptionWork implements UnfinishedWorkProvider, TeamWorkProvider, WorkSource {

    private final AdoptionMapper mapper;
    private final int dueDays;

    AdoptionWork(AdoptionMapper mapper, @Value("${freeplm.adoption.due-days}") int dueDays) {
        this.mapper = mapper;
        this.dueDays = dueDays;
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
        return mapper.findPending(userId, today, dueDays).stream().map(t -> new WorkItem(Kind.ADOPTION, "FORM", t.formId(), t.formNumber(),
                t.title(), t.boms() + " 份 BOM" + (t.assigneeId() == userId ? "" : "（代 " + t.assigneeName() + "）"), t.dueDate(), t.overdue(),
                t.createdAt())).toList();
    }

    private List<UnfinishedWork> find(long userId, TeamSubject team) {
        return mapper.findWork(userId, team).stream().map(w -> new UnfinishedWork("BOM 採用確認",
                w.formNumber() + " " + w.title() + "（" + w.bomPartNumber() + " 的 BOM）")).toList();
    }
}
