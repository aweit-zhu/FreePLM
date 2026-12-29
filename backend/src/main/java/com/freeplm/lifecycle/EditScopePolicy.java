package com.freeplm.lifecycle;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.common.ApiException;
import java.util.Collection;
import org.springframework.stereotype.Service;

/**
 * 工程資料的編輯範圍：必須有系統權限；產品專用的資料另需在適用產品的團隊，
 * 或對應該產品且進行中的專案團隊，擔任可編輯的角色。檢視不受限制。
 */
@Service
public class EditScopePolicy {

    private final TeamMapper mapper;

    EditScopePolicy(TeamMapper mapper) {
        this.mapper = mapper;
    }

    /** productIds 為資料適用的產品，空集合代表共用。 */
    public boolean canEdit(CurrentUser user, Permission permission, Collection<Long> productIds) {
        return user.has(permission) && inTeam(user, productIds);
    }

    public void requireEdit(CurrentUser user, Permission permission, Collection<Long> productIds) {
        if (!user.has(permission)) {
            throw ApiException.forbidden("permission_required", "你的角色沒有「" + permission.label() + "」權限");
        }
        if (!inTeam(user, productIds)) {
            throw ApiException.forbidden("not_in_team", "這是產品專用的資料，只有適用產品團隊中可編輯的成員能修改");
        }
    }

    private boolean inTeam(CurrentUser user, Collection<Long> productIds) {
        return productIds.isEmpty() || mapper.canEditAnyProduct(user.id(), productIds);
    }
}
