package com.freeplm.common;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 交易層級的鎖，用於無法以單一資料列或唯一限制保護的檢查，交易結束時自動釋放。 */
@Service
public class TransactionLock {

    /** 同時需要多個時，依宣告的順序取得，避免互相等待。 */
    public enum Scope {
        /** 分類的上下層。 */
        CATEGORY_TREE,
        /** 料號與一料多號檢查。 */
        PART_IDENTITY,
        /** BOM 的循環與歸屬檢查；BOM 入庫、零件入庫、歸屬變更與發行時取得。 */
        BOM_STRUCTURE,
        /** 自訂屬性的定義；寫入屬性內容時共用，修改定義時獨占。 */
        ATTRIBUTE
    }

    /** 取得鎖之前讀過的資料可能已經過時，因此一併清除快取。 */
    @Mapper
    interface LockMapper {
        @Select("SELECT pg_advisory_xact_lock(#{key})::text")
        @Options(flushCache = FlushCachePolicy.TRUE)
        String exclusive(long key);

        @Select("SELECT pg_advisory_xact_lock_shared(#{key})::text")
        @Options(flushCache = FlushCachePolicy.TRUE)
        String shared(long key);
    }

    private static final long BASE = 7_350_000L;

    private final LockMapper mapper;

    TransactionLock(LockMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void exclusive(Scope scope) {
        mapper.exclusive(BASE + scope.ordinal());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void shared(Scope scope) {
        mapper.shared(BASE + scope.ordinal());
    }
}
