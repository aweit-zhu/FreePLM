package com.freeplm.lifecycle;

import com.freeplm.access.UnfinishedWorkProvider.UnfinishedWork;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** 模擬其他模組回報的未完成工作，以使用者編號設定。 */
@Component
public class FakeTeamWork implements TeamWorkProvider {

    public final Map<Long, UnfinishedWork> work = new ConcurrentHashMap<>();

    @Override
    public List<UnfinishedWork> findByMember(long userId, TeamSubject team) {
        return work.containsKey(userId) ? List.of(work.get(userId)) : List.of();
    }
}
