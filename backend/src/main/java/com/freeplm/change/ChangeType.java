package com.freeplm.change;

import com.freeplm.version.VersionKind;
import java.util.List;

/** 可以發行、改版與停用項目的單據，名稱與單據類型代碼相同。 */
enum ChangeType {
    IC(VersionKind.PART), BA(VersionKind.BOM), DC(VersionKind.DOCUMENT),
    /** 由已核准的 ECR 開立，可以處理必須走 EC 的項目。 */
    ECN(VersionKind.values());

    /** 可以加入的項目種類。 */
    final List<VersionKind> kinds;

    ChangeType(VersionKind... kinds) {
        this.kinds = List.of(kinds);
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

    /** 只處理這種項目的單據。 */
    static ChangeType of(VersionKind kind) {
        for (ChangeType t : values()) {
            if (t.kinds.equals(List.of(kind))) {
                return t;
            }
        }
        throw new IllegalArgumentException(kind.name());
    }
}
