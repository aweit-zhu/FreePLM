package com.freeplm.change;

import com.freeplm.version.VersionKind;

/** 可以發行、改版與停用項目的單據，名稱與單據類型代碼相同。 */
enum ChangeType {
    IC(VersionKind.PART), BA(VersionKind.BOM), DC(VersionKind.DOCUMENT);

    /** 可以加入的項目種類。 */
    final VersionKind kind;

    ChangeType(VersionKind kind) {
        this.kind = kind;
    }

    /** 不是發行類單據時為 null。 */
    static ChangeType of(String typeCode) {
        for (ChangeType t : values()) {
            if (t.name().equals(typeCode)) {
                return t;
            }
        }
        return null;
    }

    static ChangeType of(VersionKind kind) {
        for (ChangeType t : values()) {
            if (t.kind == kind) {
                return t;
            }
        }
        throw new IllegalArgumentException(kind.name());
    }
}
