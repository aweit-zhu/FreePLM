package com.freeplm.change;

import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import org.springframework.stereotype.Component;

/** 送簽、採用確認與發行共用的鎖：檢查到發行之間，其他人不能發行、入庫或變更歸屬。與零件入庫的取得順序相同。 */
@Component
class ReleaseLocks {

    private final TransactionLock locks;

    ReleaseLocks(TransactionLock locks) {
        this.locks = locks;
    }

    void acquire() {
        locks.exclusive(Scope.PART_IDENTITY);
        locks.exclusive(Scope.BOM_STRUCTURE);
    }
}
