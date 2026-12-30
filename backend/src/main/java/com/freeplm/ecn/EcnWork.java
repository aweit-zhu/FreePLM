package com.freeplm.ecn;

import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import java.util.List;
import org.springframework.stereotype.Component;

/** 回報人員尚未完成的 ECN 執行項目，用於停用帳號與離開團隊前的檢查。 */
@Component
class EcnWork implements UnfinishedWorkProvider, TeamWorkProvider {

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

    private List<UnfinishedWork> find(long userId, TeamSubject team) {
        return mapper.findWork(userId, team).stream()
                .map(w -> new UnfinishedWork("執行項目", w.formNumber() + " " + w.description())).toList();
    }
}
