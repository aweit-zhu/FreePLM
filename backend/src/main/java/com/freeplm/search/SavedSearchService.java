package com.freeplm.search;

import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.search.AdvancedMapper.SavedRow;
import com.freeplm.search.AdvancedQuery.Match;
import com.freeplm.search.AdvancedQuery.Rule;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 儲存的搜尋。分享後所有登入者都能使用，但只有建立者可以修改或刪除。 */
@Service
class SavedSearchService {

    record SavedSummary(long id, String name, SearchKind type, String ownerName, boolean mine, boolean shared) {
    }

    /** labels 為各條件內容的顯示名稱，順序與 query.rules 相同。 */
    record SavedSearch(long id, String name, String ownerName, boolean mine, boolean shared, int version, AdvancedQuery query,
            List<String> labels) {
    }

    record Conditions(Long formTypeId, Match match, List<Rule> rules, boolean includeOld) {
    }

    record Columns(List<String> fields, String sort, boolean descending) {
    }

    private final AdvancedMapper mapper;
    private final AdvancedSearchService searches;
    private final JsonMapper json;

    SavedSearchService(AdvancedMapper mapper, AdvancedSearchService searches, JsonMapper json) {
        this.mapper = mapper;
        this.searches = searches;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public List<SavedSummary> list(long userId) {
        return mapper.findSaved(userId).stream()
                .map(s -> new SavedSummary(s.id(), s.name(), s.type(), s.ownerName(), s.ownerId() == userId, s.shared())).toList();
    }

    @Transactional(readOnly = true)
    public SavedSearch get(long id, long userId) {
        SavedRow s = require(id, userId);
        Conditions c = json.treeToValue(s.conditions(), Conditions.class);
        Columns o = json.treeToValue(s.columns(), Columns.class);
        AdvancedQuery query = new AdvancedQuery(s.type(), c.formTypeId(), c.match(), c.rules(), c.includeOld(), o.fields(),
                o.sort(), o.descending());
        return new SavedSearch(s.id(), s.name(), s.ownerName(), s.ownerId() == userId, s.shared(), s.version(), query,
                searches.labels(query));
    }

    @Transactional
    public SavedSearch create(String name, boolean shared, AdvancedQuery query, long userId) {
        checkContent(name, null, query, userId);
        return get(mapper.insert(userId, name.strip(), query.type(), conditions(query), columns(query), shared), userId);
    }

    @Transactional
    public SavedSearch update(long id, String name, boolean shared, AdvancedQuery query, int version, long userId) {
        requireOwned(id, userId);
        checkContent(name, id, query, userId);
        OptimisticLock.check(mapper.update(id, name.strip(), query.type(), conditions(query), columns(query), shared, version));
        return get(id, userId);
    }

    @Transactional
    public void delete(long id, long userId) {
        requireOwned(id, userId);
        mapper.delete(id);
    }

    private void checkContent(String name, Long id, AdvancedQuery query, long userId) {
        if (mapper.nameTaken(userId, name.strip(), id)) {
            throw ApiException.invalid("name", "duplicate_name", "你已經有同名的搜尋，請使用其他名稱");
        }
        searches.check(query, userId);
    }

    /** 沒有分享的搜尋對其他人視為不存在。 */
    private SavedRow require(long id, long userId) {
        SavedRow row = mapper.findSavedById(id);
        if (row == null || row.ownerId() != userId && !row.shared()) {
            throw ApiException.notFound("這個搜尋，可能已被刪除或取消分享");
        }
        return row;
    }

    private void requireOwned(long id, long userId) {
        if (require(id, userId).ownerId() != userId) {
            throw ApiException.forbidden("not_owner", "只有建立者可以修改或刪除這個搜尋，你可以另存為自己的搜尋");
        }
    }

    private JsonNode conditions(AdvancedQuery q) {
        return json.valueToTree(new Conditions(q.type() == SearchKind.FORM ? q.formTypeId() : null, q.match(), q.rules(), q.includeOld()));
    }

    private JsonNode columns(AdvancedQuery q) {
        return json.valueToTree(new Columns(q.columns(), q.sort(), q.descending()));
    }
}
