package com.freeplm.lifecycle;

import com.freeplm.audit.AuditSubject;

/** 有階段與團隊的對象。與資料表相同，productId 與 projectId 恰填一個。 */
public record TeamSubject(Long productId, Long projectId) {

    public enum Kind {
        PRODUCT("產品", "PRODUCT_MANAGER", "產品經理", AuditSubject.PRODUCT),
        PROJECT("專案", "PROJECT_MANAGER", "專案經理", AuditSubject.PROJECT);

        final String label;
        final String managerRole;
        final String managerLabel;
        final AuditSubject audit;

        Kind(String label, String managerRole, String managerLabel, AuditSubject audit) {
            this.label = label;
            this.managerRole = managerRole;
            this.managerLabel = managerLabel;
            this.audit = audit;
        }

        /** 產品經理只能用於產品，專案經理只能用於專案，其他角色兩者皆可。 */
        boolean accepts(String roleCode) {
            Kind other = this == PRODUCT ? PROJECT : PRODUCT;
            return !other.managerRole.equals(roleCode);
        }
    }

    public TeamSubject {
        if ((productId == null) == (projectId == null)) {
            throw new IllegalArgumentException("產品與專案必須恰填一個");
        }
    }

    public static TeamSubject of(Kind kind, long id) {
        return kind == Kind.PRODUCT ? product(id) : project(id);
    }

    public static TeamSubject product(long id) {
        return new TeamSubject(id, null);
    }

    public static TeamSubject project(long id) {
        return new TeamSubject(null, id);
    }

    public Kind kind() {
        return productId != null ? Kind.PRODUCT : Kind.PROJECT;
    }

    public long id() {
        return productId != null ? productId : projectId;
    }
}
