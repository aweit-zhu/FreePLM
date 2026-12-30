package com.freeplm.search;

import com.freeplm.common.PageQuery;
import com.freeplm.search.SearchService.SearchResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 全域搜尋，所有登入者都能使用。 */
@RestController
class SearchController {

    record Query(@Size(max = 200) String q, SearchKind type, Boolean includeOld) {
    }

    private final SearchService service;

    SearchController(SearchService service) {
        this.service = service;
    }

    @GetMapping("/api/search")
    SearchResult search(@Valid Query query, @Valid PageQuery page) {
        return service.search(query.q(), query.type(), Boolean.TRUE.equals(query.includeOld()), page);
    }
}
