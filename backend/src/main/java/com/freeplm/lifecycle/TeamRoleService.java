package com.freeplm.lifecycle;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.OptimisticLock;
import com.freeplm.lifecycle.TeamRoleMapper.RoleRow;
import com.freeplm.lifecycle.TeamSubject.Kind;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 團隊角色的設定。用過的角色只能停用，以保留過去的成員與簽核紀錄。 */
@Service
class TeamRoleService {

    /** manager 為產品經理或專案經理：每個團隊都需要，因此不能改名、停用或取消管理團隊。 */
    record RoleSetting(RoleRow role, boolean manager) {
    }

    record RoleInput(String label, boolean canEdit, boolean canManage) {
    }

    private final TeamRoleMapper mapper;
    private final AuditService audit;

    TeamRoleService(TeamRoleMapper mapper, AuditService audit) {
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<RoleSetting> roles() {
        return mapper.findAll().stream().map(TeamRoleService::view).toList();
    }

    @Transactional
    public RoleSetting create(RoleInput input, long actorId) {
        requireUniqueLabel(input, null);
        String code = "CUSTOM_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        RoleRow role = mapper.find(mapper.insert(code, input.label().strip(), input.canEdit(), input.canManage(), actorId));
        audit.record(actorId, AuditAction.CREATE, target(role), null, snapshot(role), null);
        return view(role);
    }

    @Transactional
    public RoleSetting update(long id, RoleInput input, boolean active, int version, long actorId) {
        RoleRow before = require(id);
        requireUniqueLabel(input, id);
        if (isManager(before) && (!active || !input.canManage() || !input.label().strip().equals(before.label()))) {
            throw ApiException.conflict("manager_role", "「" + before.label() + "」負責管理團隊，不能改名、停用或取消管理團隊的權限");
        }
        if (before.active() && !active) {
            List<FieldError> uses = mapper.findUses(id).stream().map(u -> new FieldError(null, "role_in_use", u)).toList();
            if (!uses.isEmpty()) {
                throw new ApiException(HttpStatus.CONFLICT, "role_in_use",
                        "「" + before.label() + "」還用於使用中的設定，請先改用其他角色並發布", uses);
            }
        }
        OptimisticLock.check(mapper.update(id, input.label().strip(), input.canEdit(), input.canManage(), active, version, actorId));
        RoleRow after = mapper.find(id);
        audit.recordUpdate(actorId, target(after), snapshot(before), snapshot(after));
        return view(after);
    }

    @Transactional
    public void delete(long id, int version, long actorId) {
        RoleRow role = require(id);
        if (role.builtin()) {
            throw ApiException.conflict("builtin_role", "系統提供的角色不能刪除，不需要時可以停用");
        }
        try {
            OptimisticLock.check(mapper.delete(id, version));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("role_in_use", "「" + role.label() + "」已經用於團隊或設定，不能刪除，可以改為停用");
        }
        audit.record(actorId, AuditAction.DELETE, target(role), snapshot(role), null, null);
    }

    private void requireUniqueLabel(RoleInput input, Long exceptId) {
        if (mapper.labelExists(input.label().strip(), exceptId)) {
            throw ApiException.invalid("label", "duplicate_label", "已有相同名稱的團隊角色");
        }
    }

    private RoleRow require(long id) {
        RoleRow role = mapper.find(id);
        if (role == null) {
            throw ApiException.notFound("團隊角色");
        }
        return role;
    }

    private static boolean isManager(RoleRow role) {
        return Arrays.stream(Kind.values()).anyMatch(k -> k.managerRole.equals(role.code()));
    }

    private static RoleSetting view(RoleRow role) {
        return new RoleSetting(role, isManager(role));
    }

    private static AuditService.Target target(RoleRow role) {
        return new AuditService.Target(AuditSubject.TEAM_ROLE, role.id(), role.label());
    }

    private static Map<String, Object> snapshot(RoleRow role) {
        return Map.of("name", role.label(), "canEdit", role.canEdit(), "canManage", role.canManage(), "active", role.active());
    }
}
