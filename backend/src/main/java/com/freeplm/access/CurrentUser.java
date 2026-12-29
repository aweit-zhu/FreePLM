package com.freeplm.access;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** 目前登入者。權限於每次請求由資料庫載入。 */
public record CurrentUser(long id, String username, String displayName, boolean mustChangePassword,
        Set<String> permissions, UUID tokenId, Instant tokenExpiresAt) {

    public boolean has(Permission permission) {
        return permissions.contains(permission.code());
    }
}
