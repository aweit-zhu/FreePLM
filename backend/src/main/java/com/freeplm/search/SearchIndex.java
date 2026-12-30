package com.freeplm.search;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 更新搜尋索引。各模組在新增、修改、入庫、發行或刪除資料後，於同一交易的最後呼叫。 */
@Service
public class SearchIndex {

    private final SearchMapper mapper;

    SearchIndex(SearchMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void refresh(SearchKind kind, long id) {
        mapper.refresh(kind, id);
    }
}
