package com.freeplm.audit;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import jakarta.validation.Valid;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/audit-logs")
class AuditController {

    private final AuditMapper mapper;

    AuditController(AuditMapper mapper) {
        this.mapper = mapper;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('audit.view')")
    PageResult<AuditEntry> search(AuditFilter filter, @Valid PageQuery page) {
        return query(filter, page);
    }

    /** 單筆資料的異動歷程。 */
    @GetMapping("/subjects/{type}/{id}")
    PageResult<AuditEntry> history(@PathVariable AuditSubject type, @PathVariable long id, @Valid PageQuery page,
            @AuthenticationPrincipal CurrentUser user) {
        if (!type.historyVisibleToAll() && !user.has(Permission.AUDIT_VIEW)) {
            throw new AccessDeniedException("需要稽核查詢權限");
        }
        return query(AuditFilter.ofSubject(type, id), page);
    }

    private PageResult<AuditEntry> query(AuditFilter filter, PageQuery page) {
        return PageResult.of(mapper.find(filter, page.size(), page.offset()), mapper.count(filter), page);
    }
}
