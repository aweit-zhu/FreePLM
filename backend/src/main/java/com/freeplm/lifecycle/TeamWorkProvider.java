package com.freeplm.lifecycle;

import com.freeplm.access.UnfinishedWorkProvider.UnfinishedWork;
import java.util.List;

/** 各模組回報成員在某個團隊中尚未完成的工作；仍有工作時不能離開團隊。 */
public interface TeamWorkProvider {

    List<UnfinishedWork> findByMember(long userId, TeamSubject team);
}
