package com.freeplm.common;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 流水號。取號與業務資料在同一交易，交易回復時號碼也會一併收回。 */
@Service
public class NumberSequence {

    @Mapper
    interface SequenceMapper {
        @Select(affectData = true, value = """
                INSERT INTO number_sequence (sequence_key, next_value) VALUES (#{key}, 2)
                ON CONFLICT (sequence_key) DO UPDATE SET next_value = number_sequence.next_value + 1
                RETURNING next_value - 1
                """)
        long next(String key);
    }

    private final SequenceMapper mapper;

    NumberSequence(SequenceMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public long next(String key) {
        return mapper.next(key);
    }
}
