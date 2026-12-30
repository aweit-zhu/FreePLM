package com.freeplm.search;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.search.AdvancedSearchService.Found;
import com.freeplm.search.SavedSearchService.SavedSearch;
import com.freeplm.search.SavedSearchService.SavedSummary;
import com.freeplm.search.SearchField.Choice;
import com.freeplm.search.SearchField.Reference;
import com.freeplm.search.SearchField.Type;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 進階搜尋與儲存的搜尋，所有登入者都能使用。 */
@RestController
@RequestMapping("/api/search")
class AdvancedSearchController {

    record FieldView(String key, String label, Type type, Reference reference, List<Choice> choices) {
    }

    /** formTypes 只在單據提供。 */
    record Options(List<FieldView> fields, List<Choice> formTypes) {
    }

    record Save(@NotBlank @Size(max = 100) String name, boolean shared, @NotNull @Valid AdvancedQuery query, Integer version) {
    }

    private final AdvancedSearchService searches;
    private final SavedSearchService saved;

    AdvancedSearchController(AdvancedSearchService searches, SavedSearchService saved) {
        this.searches = searches;
        this.saved = saved;
    }

    @GetMapping("/fields")
    Options fields(@RequestParam SearchKind type, @RequestParam(required = false) Long formTypeId) {
        return new Options(searches.fields(type, formTypeId).stream()
                .map(f -> new FieldView(f.key(), f.label(), f.type(), f.reference(), f.choices())).toList(),
                type == SearchKind.FORM ? searches.formTypes() : List.of());
    }

    @PostMapping("/advanced")
    PageResult<Found> search(@RequestBody @Valid AdvancedQuery query, @Valid PageQuery page,
            @AuthenticationPrincipal CurrentUser me) {
        return searches.search(query, page, me.id());
    }

    @PostMapping("/advanced/export")
    void export(@RequestBody @Valid AdvancedQuery query, @AuthenticationPrincipal CurrentUser me, HttpServletResponse response)
            throws IOException {
        searches.export(query, me.id(), response);
    }

    @GetMapping("/saved")
    List<SavedSummary> list(@AuthenticationPrincipal CurrentUser me) {
        return saved.list(me.id());
    }

    @GetMapping("/saved/{id}")
    SavedSearch get(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        return saved.get(id, me.id());
    }

    @PostMapping("/saved")
    @ResponseStatus(HttpStatus.CREATED)
    SavedSearch create(@RequestBody @Valid Save r, @AuthenticationPrincipal CurrentUser me) {
        return saved.create(r.name(), r.shared(), r.query(), me.id());
    }

    @PutMapping("/saved/{id}")
    SavedSearch update(@PathVariable long id, @RequestBody @Valid Save r, @AuthenticationPrincipal CurrentUser me) {
        return saved.update(id, r.name(), r.shared(), r.query(), r.version() == null ? 0 : r.version(), me.id());
    }

    @DeleteMapping("/saved/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, @AuthenticationPrincipal CurrentUser me) {
        saved.delete(id, me.id());
    }
}
