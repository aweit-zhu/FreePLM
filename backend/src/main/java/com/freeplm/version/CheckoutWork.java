package com.freeplm.version;

import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.lifecycle.TeamWorkProvider;
import com.freeplm.version.VersionMapper.CheckedOut;
import java.util.List;
import org.springframework.stereotype.Component;

/** 停用帳號與移出團隊時，列出仍在出庫中的資料。 */
@Component
class CheckoutWork implements UnfinishedWorkProvider, TeamWorkProvider {

    private final VersionMapper mapper;

    CheckoutWork(VersionMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<UnfinishedWork> findByUser(long userId) {
        return toWork(mapper.findByUser(userId));
    }

    @Override
    public List<UnfinishedWork> findByMember(long userId, TeamSubject team) {
        return toWork(mapper.findByMember(userId, team.productId(), team.projectId()));
    }

    private static List<UnfinishedWork> toWork(List<CheckedOut> rows) {
        return rows.stream().map(r -> new UnfinishedWork("出庫中", r.kind().label() + " " + r.number() + " " + r.rev() + " 版")).toList();
    }
}
