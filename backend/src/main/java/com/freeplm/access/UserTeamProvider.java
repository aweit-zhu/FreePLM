package com.freeplm.access;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 提供人員設定頁顯示的所屬團隊與角色。 */
public interface UserTeamProvider {

    Map<Long, List<String>> findTeams(Collection<Long> userIds);
}
