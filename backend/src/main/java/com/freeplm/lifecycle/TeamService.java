package com.freeplm.lifecycle;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.access.UnfinishedWorkProvider;
import com.freeplm.access.UserTeamProvider;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.lifecycle.TeamMapper.Member;
import com.freeplm.lifecycle.TeamMapper.PersonRow;
import com.freeplm.lifecycle.TeamMapper.TeamRole;
import com.freeplm.lifecycle.TeamMapper.UserTeamRow;
import com.freeplm.lifecycle.TeamSubject.Kind;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 產品與專案的團隊成員。成員由團隊經理維護；能建立產品與專案的人只能指派或移除經理。 */
@Service
public class TeamService implements UnfinishedWorkProvider, UserTeamProvider {

    /** canManage 可維護所有成員；canAssignManager 只能指派或移除經理（managerRole）。 */
    record TeamView(List<Member> members, String managerRole, boolean canManage, boolean canAssignManager) {
    }

    private final TeamMapper mapper;
    private final AuditService audit;
    private final List<TeamWorkProvider> workProviders;

    TeamService(TeamMapper mapper, AuditService audit, List<TeamWorkProvider> workProviders) {
        this.mapper = mapper;
        this.audit = audit;
        this.workProviders = workProviders;
    }

    /** 可指派於此類團隊的角色。 */
    List<TeamRole> assignableRoles(Kind kind) {
        return mapper.findRoles().stream().filter(r -> r.active() && kind.accepts(r.code())).toList();
    }

    @Transactional(readOnly = true)
    TeamView view(TeamSubject team, CurrentUser me) {
        require(team, team.kind() == Kind.PRODUCT ? mapper.findProductCode(team.id()) : mapper.findProjectCode(team.id()));
        return new TeamView(mapper.findMembers(team), team.kind().managerRole, isManager(team, me),
                me.has(Permission.PRODUCT_MANAGE));
    }

    public boolean isManager(TeamSubject team, CurrentUser user) {
        return isManager(team, user.id());
    }

    public boolean isManager(TeamSubject team, long userId) {
        return mapper.isManager(team, userId);
    }

    /** 目前的成員中帳號啟用者，不重複。 */
    public Set<Long> activeMembers(TeamSubject team) {
        return mapper.findMembers(team).stream().filter(m -> m.leftOn() == null && m.userActive()).map(Member::userId)
                .collect(Collectors.toSet());
    }

    /** 是否為團隊中擔任指定角色的現任成員。 */
    public boolean hasRole(TeamSubject team, long userId, long roleId) {
        return mapper.findMembers(team).stream()
                .anyMatch(m -> m.leftOn() == null && m.userId() == userId && m.teamRoleId() == roleId);
    }

    /** 團隊中目前擔任指定角色、且帳號啟用中的人員。 */
    public List<Long> activeHolders(TeamSubject team, long roleId) {
        return mapper.findMembers(team).stream().filter(m -> m.leftOn() == null && m.userActive() && m.teamRoleId() == roleId)
                .map(Member::userId).toList();
    }

    /** 啟用中的團隊角色與名稱。 */
    public Map<Long, String> activeRoles() {
        return mapper.findRoles().stream().filter(TeamRole::active).collect(Collectors.toMap(TeamRole::id, TeamRole::label));
    }

    /** 啟用中且適用於此類團隊的角色與名稱。 */
    public Map<Long, String> activeRoles(Kind kind) {
        return assignableRoles(kind).stream().collect(Collectors.toMap(TeamRole::id, TeamRole::label));
    }

    /** 建立產品或專案時指派第一位經理。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assignFirstManager(TeamSubject team, long userId, long actorId) {
        TeamRole role = mapper.findRoles().stream().filter(r -> r.code().equals(team.kind().managerRole)).findFirst()
                .orElseThrow();
        join(team, lock(team), userId, role, "managerId", actorId);
    }

    @Transactional
    void addMember(TeamSubject team, long userId, long roleId, CurrentUser me) {
        String code = lock(team);
        TeamRole role = assignableRoles(team.kind()).stream().filter(r -> r.id() == roleId).findFirst().orElse(null);
        requireAuthority(team, role == null ? null : role.code(), me);
        if (role == null) {
            throw ApiException.invalid("teamRoleId", "role_unavailable",
                    "這個角色不存在、已停用或不適用於" + team.kind().label);
        }
        join(team, code, userId, role, "userId", me.id());
    }

    @Transactional
    void removeMember(TeamSubject team, long memberId, CurrentUser me) {
        String code = lock(team);
        List<Member> current = mapper.findMembers(team).stream().filter(m -> m.leftOn() == null).toList();
        Member member = current.stream().filter(m -> m.id() == memberId).findFirst().orElse(null);
        requireAuthority(team, member == null ? null : member.roleCode(), me);
        if (member == null) {
            throw ApiException.notFound("團隊成員");
        }
        List<Member> others = current.stream().filter(m -> m != member).toList();
        String managerRole = team.kind().managerRole;
        if (member.roleCode().equals(managerRole)
                && others.stream().noneMatch(m -> m.userActive() && m.roleCode().equals(managerRole))) {
            throw ApiException.conflict("last_team_manager", "這是唯一的" + team.kind().managerLabel + "，請先指派接任者");
        }
        if (others.stream().noneMatch(m -> m.userId() == member.userId())) {
            requireNoWork(team, member);
        }
        mapper.leave(memberId, BusinessDate.today(), me.id());
        audit.record(me.id(), AuditAction.MEMBER_REMOVED, target(team, code),
                snapshot(member.displayName(), member.roleLabel()), null, null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteTeam(TeamSubject team) {
        mapper.deleteMembers(team);
    }

    @Override
    public List<UnfinishedWork> findByUser(long userId) {
        return mapper.findTeamsOfUsers(List.of(userId)).stream().map(t -> new UnfinishedWork("團隊角色", describe(t))).toList();
    }

    @Override
    public Map<Long, List<String>> findTeams(Collection<Long> userIds) {
        return mapper.findTeamsOfUsers(userIds).stream().collect(Collectors.groupingBy(UserTeamRow::userId,
                Collectors.mapping(TeamService::describe, Collectors.toList())));
    }

    private void join(TeamSubject team, String code, long userId, TeamRole role, String userField, long actorId) {
        PersonRow person = mapper.findPerson(userId);
        if (person == null || !person.active()) {
            throw ApiException.invalid(userField, "user_unavailable", "這位人員不存在或已停用");
        }
        if (mapper.findMembers(team).stream()
                .anyMatch(m -> m.leftOn() == null && m.userId() == userId && m.teamRoleId() == role.id())) {
            throw ApiException.invalid("teamRoleId", "duplicate_member", person.displayName() + " 已經是" + role.label());
        }
        mapper.insertMember(team, userId, role.id(), BusinessDate.today(), actorId);
        audit.record(actorId, AuditAction.MEMBER_ADDED, target(team, code), null,
                snapshot(person.displayName(), role.label()), null);
    }

    private void requireAuthority(TeamSubject team, String roleCode, CurrentUser me) {
        boolean assigningManager = me.has(Permission.PRODUCT_MANAGE) && team.kind().managerRole.equals(roleCode);
        if (!assigningManager && !isManager(team, me)) {
            throw new AccessDeniedException("不是團隊經理");
        }
    }

    private void requireNoWork(TeamSubject team, Member member) {
        List<ApiException.FieldError> work = workProviders.stream()
                .flatMap(p -> p.findByMember(member.userId(), team).stream())
                .map(w -> new ApiException.FieldError(null, "unfinished_work", w.kind() + "：" + w.label())).toList();
        if (!work.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "unfinished_work",
                    member.displayName() + " 在這個團隊還有未完成的工作，請先處理或改派", work);
        }
    }

    private String lock(TeamSubject team) {
        return require(team, team.kind() == Kind.PRODUCT ? mapper.lockProduct(team.id()) : mapper.lockProject(team.id()));
    }

    private static String require(TeamSubject team, String code) {
        if (code == null) {
            throw ApiException.notFound(team.kind().label);
        }
        return code;
    }

    private static AuditService.Target target(TeamSubject team, String code) {
        return new AuditService.Target(team.kind().audit, team.id(), code);
    }

    private static Map<String, Object> snapshot(String member, String role) {
        return Map.of("member", member, "teamRole", role);
    }

    private static String describe(UserTeamRow t) {
        return t.code() + " " + t.name() + "（" + t.roleLabel() + "）";
    }
}
