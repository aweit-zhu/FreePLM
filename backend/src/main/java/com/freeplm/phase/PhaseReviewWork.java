package com.freeplm.phase;

import com.freeplm.access.UnfinishedWorkProvider.UnfinishedWork;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import java.util.List;
import org.springframework.stereotype.Component;

/** 經理離開團隊前，須先完成、取消或移交自己的階段審查單。 */
@Component
class PhaseReviewWork implements TeamWorkProvider {

    private final PhaseMapper mapper;

    PhaseReviewWork(PhaseMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<UnfinishedWork> findByMember(long userId, TeamSubject team) {
        return mapper.findWork(userId, team).stream().map(w -> new UnfinishedWork("階段審查單", w.formNumber() + " " + w.title())).toList();
    }
}
