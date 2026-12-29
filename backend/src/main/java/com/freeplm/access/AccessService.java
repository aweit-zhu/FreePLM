package com.freeplm.access;

import com.freeplm.access.AccessMapper.RolePermissionRow;
import com.freeplm.access.AccessMapper.RoleRow;
import com.freeplm.access.AccessMapper.UserRoleRow;
import com.freeplm.access.AccessMapper.UserRow;
import com.freeplm.access.UnfinishedWorkProvider.UnfinishedWork;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.NumberSequence;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 人員、角色與權限設定。 */
@Service
class AccessService {

    record RoleRef(long id, String name) {
    }

    record UserView(long id, String username, String displayName, boolean active, Instant lockedUntil,
            boolean mustChangePassword, int version, List<RoleRef> roles, List<String> teams) {
    }

    record RoleView(long id, String code, String name, boolean builtin, boolean active, int userCount, int version,
            List<String> permissions) {
    }

    /** 臨時密碼只在建立或重設當下回傳一次。 */
    record IssuedPassword(UserView user, String temporaryPassword) {
    }

    record Deactivation(UserView user, List<UnfinishedWork> unfinishedWork) {
    }

    private final AccessMapper mapper;
    private final AuthMapper authMapper;
    private final Passwords passwords;
    private final AuditService audit;
    private final NumberSequence sequence;
    private final List<UnfinishedWorkProvider> workProviders;
    private final UserTeamProvider userTeams;

    AccessService(AccessMapper mapper, AuthMapper authMapper, Passwords passwords, AuditService audit,
            NumberSequence sequence, List<UnfinishedWorkProvider> workProviders, UserTeamProvider userTeams) {
        this.mapper = mapper;
        this.authMapper = authMapper;
        this.passwords = passwords;
        this.audit = audit;
        this.sequence = sequence;
        this.workProviders = workProviders;
        this.userTeams = userTeams;
    }

    // ---- 人員 ----

    @Transactional(readOnly = true)
    public PageResult<UserView> findUsers(String keyword, Boolean active, PageQuery page) {
        String text = keyword == null || keyword.isBlank() ? null : keyword.strip();
        return PageResult.of(toViews(mapper.findUsers(text, active, page.size(), page.offset())),
                mapper.countUsers(text, active), page);
    }

    @Transactional(readOnly = true)
    public UserView getUser(long id) {
        UserRow row = mapper.findUser(id);
        if (row == null) {
            throw ApiException.notFound("使用者");
        }
        return toViews(List.of(row)).get(0);
    }

    @Transactional
    public IssuedPassword createUser(String username, String displayName, Set<Long> roleIds, long actorId) {
        mapper.lockAccess();
        String name = username.strip().toLowerCase(Locale.ROOT);
        if (mapper.usernameExists(name)) {
            throw ApiException.invalid("username", "duplicate_username", "此帳號已存在");
        }
        String password = passwords.temporary();
        long id = mapper.insertUser(name, displayName.strip(), passwords.hash(password), actorId);
        saveRoles(id, roleIds, Set.of());
        UserView user = getUser(id);
        audit.record(actorId, AuditAction.CREATE, target(user), null, snapshot(user), null);
        return new IssuedPassword(user, password);
    }

    @Transactional
    public UserView updateUser(long id, String displayName, Set<Long> roleIds, int version, long actorId) {
        mapper.lockAccess();
        UserView before = getUser(id);
        OptimisticLock.check(mapper.updateUser(id, displayName.strip(), version, actorId));
        saveRoles(id, roleIds, before.roles().stream().map(RoleRef::id).collect(Collectors.toSet()));
        requireManager();
        UserView after = getUser(id);
        audit.recordUpdate(actorId, target(after), snapshot(before), snapshot(after));
        return after;
    }

    @Transactional
    public Deactivation deactivateUser(long id, int version, long actorId) {
        UserView user = setActive(id, false, version, actorId);
        requireManager();
        return new Deactivation(user, workProviders.stream().flatMap(p -> p.findByUser(id).stream()).toList());
    }

    @Transactional
    public UserView activateUser(long id, int version, long actorId) {
        return setActive(id, true, version, actorId);
    }

    @Transactional
    public IssuedPassword resetPassword(long id, long actorId) {
        UserView user = getUser(id);
        String password = passwords.temporary();
        authMapper.updatePassword(id, passwords.hash(password), true, actorId);
        audit.record(actorId, AuditAction.PASSWORD_RESET, target(user));
        return new IssuedPassword(getUser(id), password);
    }

    private UserView setActive(long id, boolean active, int version, long actorId) {
        mapper.lockAccess();
        UserView before = getUser(id);
        if (before.active() == active) {
            throw ApiException.conflict("status_unchanged", active ? "此帳號已是啟用狀態" : "此帳號已停用");
        }
        OptimisticLock.check(mapper.setUserActive(id, active, version, actorId));
        audit.record(actorId, active ? AuditAction.ACTIVATE : AuditAction.DEACTIVATE, target(before));
        return getUser(id);
    }

    /** 已停用的角色不能新指派，但可以保留原本的指派。 */
    private void saveRoles(long userId, Set<Long> roleIds, Set<Long> existing) {
        if (roleIds.isEmpty()) {
            throw ApiException.invalid("roleIds", "role_required", "至少需要一個角色");
        }
        mapper.deleteUserRoles(userId);
        for (long roleId : new TreeSet<>(roleIds)) {
            RoleRow role = mapper.findRole(roleId);
            if (role == null || (!role.active() && !existing.contains(roleId))) {
                throw ApiException.invalid("roleIds", "role_unavailable", "角色不存在或已停用");
            }
            mapper.insertUserRole(userId, roleId);
        }
    }

    // ---- 角色 ----

    @Transactional(readOnly = true)
    public List<RoleView> findRoles() {
        Map<Long, List<String>> permissions = mapper.findRolePermissions().stream()
                .filter(p -> Permission.exists(p.permissionCode()))
                .collect(Collectors.groupingBy(RolePermissionRow::roleId,
                        Collectors.mapping(RolePermissionRow::permissionCode, Collectors.toList())));
        return mapper.findRoles().stream().map(r -> new RoleView(r.id(), r.code(), r.name(), r.isBuiltin(), r.active(),
                r.userCount(), r.version(), permissions.getOrDefault(r.id(), List.of()))).toList();
    }

    @Transactional
    public RoleView createRole(String name, Set<String> permissions, long actorId) {
        mapper.lockAccess();
        requireUniqueRoleName(name.strip(), 0);
        long id = mapper.insertRole("CUSTOM_" + sequence.next("ROLE"), name.strip(), actorId);
        savePermissions(id, permissions);
        RoleView role = getRole(id);
        audit.record(actorId, AuditAction.CREATE, target(role), null, snapshot(role), null);
        return role;
    }

    @Transactional
    public RoleView updateRole(long id, String name, boolean active, Set<String> permissions, int version, long actorId) {
        mapper.lockAccess();
        RoleView before = getRole(id);
        if (before.builtin() && !active) {
            throw ApiException.conflict("builtin_role", "內建角色不能停用");
        }
        requireUniqueRoleName(name.strip(), id);
        OptimisticLock.check(mapper.updateRole(id, name.strip(), active, version, actorId));
        savePermissions(id, permissions);
        requireManager();
        RoleView after = getRole(id);
        audit.recordUpdate(actorId, target(after), snapshot(before), snapshot(after));
        return after;
    }

    private RoleView getRole(long id) {
        return findRoles().stream().filter(r -> r.id() == id).findFirst()
                .orElseThrow(() -> ApiException.notFound("角色"));
    }

    private void requireUniqueRoleName(String name, long exceptId) {
        if (mapper.roleNameExists(name, exceptId)) {
            throw ApiException.invalid("name", "duplicate_role_name", "已有相同名稱的角色");
        }
    }

    private void savePermissions(long roleId, Collection<String> permissions) {
        mapper.deleteRolePermissions(roleId);
        for (String code : new TreeSet<>(permissions)) {
            if (!Permission.exists(code)) {
                throw ApiException.invalid("permissions", "unknown_permission", "權限代碼不存在：" + code);
            }
            mapper.insertRolePermission(roleId, code);
        }
    }

    /** 異動後若沒有任何啟用中的使用者能管理權限，整筆回復。 */
    private void requireManager() {
        if (mapper.countManagers() == 0) {
            throw ApiException.conflict("last_manager", "至少要保留一位啟用中、能維護人員與權限的使用者");
        }
    }

    // ---- 轉換 ----

    private List<UserView> toViews(List<UserRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<RoleRef>> roles = mapper.findUserRoles(rows.stream().map(UserRow::id).toList()).stream()
                .collect(Collectors.groupingBy(UserRoleRow::userId,
                        Collectors.mapping(r -> new RoleRef(r.roleId(), r.roleName()), Collectors.toList())));
        Map<Long, List<String>> teams = userTeams.findTeams(rows.stream().map(UserRow::id).toList());
        return rows.stream().map(u -> new UserView(u.id(), u.username(), u.displayName(), u.active(), u.lockedUntil(),
                u.mustChangePassword(), u.version(), roles.getOrDefault(u.id(), List.of()),
                teams.getOrDefault(u.id(), List.of()))).toList();
    }

    private static AuditService.Target target(UserView u) {
        return new AuditService.Target(AuditSubject.USER, u.id(), u.username());
    }

    private static AuditService.Target target(RoleView r) {
        return new AuditService.Target(AuditSubject.ROLE, r.id(), r.name());
    }

    private static Map<String, Object> snapshot(UserView u) {
        return Map.of("username", u.username(), "displayName", u.displayName(), "active", u.active(), "roles",
                u.roles().stream().map(RoleRef::name).toList());
    }

    private static Map<String, Object> snapshot(RoleView r) {
        return Map.of("name", r.name(), "active", r.active(), "permissions", r.permissions());
    }
}
