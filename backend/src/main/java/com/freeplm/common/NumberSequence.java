package com.freeplm.common;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Options.FlushCachePolicy;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 流水號。取號與業務資料在同一交易，交易回復時號碼也會一併收回。 */
@Service
public class NumberSequence {

    @Mapper
    interface SequenceMapper {
        /** 同一交易可能連續取號，不可使用快取的結果。 */
        @Options(flushCache = FlushCachePolicy.TRUE)
        @Select(affectData = true, value = """
                INSERT INTO number_sequence (sequence_key, next_value) VALUES (#{key}, #{count} + 1)
                ON CONFLICT (sequence_key) DO UPDATE SET next_value = number_sequence.next_value + #{count}
                RETURNING next_value - #{count}
                """)
        long next(@Param("key") String key, @Param("count") int count);
    }

    private final SequenceMapper mapper;

    NumberSequence(SequenceMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(String key) {
        return next(key, 1);
    }

    /** 一次取得連續 count 個號碼，回傳第一個。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(String key, int count) {
        return mapper.next(key, count);
    }
}
