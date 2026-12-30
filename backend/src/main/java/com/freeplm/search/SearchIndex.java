package com.freeplm.search;

import java.util.Collection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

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

    /** 整批新增的資料；ids 原本不可在索引內。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(SearchKind kind, Collection<Long> ids) {
        ArrayNode values = JsonNodeFactory.instance.arrayNode();
        ids.forEach(values::add);
        mapper.add(kind, values);
    }
}
