package com.freeplm.supplier;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.supplier.CompanyMapper.Company;
import com.freeplm.supplier.CompanyMapper.CompanyFilter;
import com.freeplm.supplier.CompanyMapper.CompanyPart;
import com.freeplm.supplier.CompanyMapper.Role;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 製造商與供應商。廠商只能停用，不能刪除，既有的製造商料號與報價才能保留來源。 */
@Service
class CompanyService {

    record CompanyContent(String name, boolean manufacturer, boolean supplier, String contact) {

        CompanyContent {
            name = name.strip();
            contact = Texts.orEmpty(contact);
        }
    }

    private final CompanyMapper mapper;
    private final AuditService audit;
    private final SearchIndex search;

    CompanyService(CompanyMapper mapper, AuditService audit, SearchIndex search) {
        this.mapper = mapper;
        this.audit = audit;
        this.search = search;
    }

    @Transactional(readOnly = true)
    public PageResult<Company> find(CompanyFilter filter, PageQuery page) {
        CompanyFilter f = new CompanyFilter(Texts.orNull(filter.keyword()), filter.role(), filter.active());
        return PageResult.of(mapper.find(f, page.size(), page.offset()), mapper.count(f), page);
    }

    @Transactional(readOnly = true)
    public Company get(long id) {
        Company c = mapper.findById(id);
        if (c == null) {
            throw ApiException.notFound("廠商");
        }
        return c;
    }

    @Transactional(readOnly = true)
    public PageResult<CompanyPart> parts(long id, PageQuery page) {
        get(id);
        return PageResult.of(mapper.findParts(id, page.size(), page.offset()), mapper.countParts(id), page);
    }

    @Transactional
    public Company create(String code, CompanyContent content, long actorId) {
        requireKind(content);
        String normalized = Texts.code(code);
        if (mapper.codeTaken(normalized)) {
            throw ApiException.invalid("code", "duplicate_code", "已有相同代碼的廠商");
        }
        long id = mapper.insert(normalized, content.name(), content.manufacturer(), content.supplier(), content.contact(), actorId);
        Company created = get(id);
        audit.record(actorId, AuditAction.CREATE, target(created), null, snapshot(created), null);
        search.refresh(SearchKind.SUPPLIER, id);
        return created;
    }

    @Transactional
    public Company update(long id, CompanyContent content, boolean active, int version, long actorId) {
        Company before = get(id);
        requireKind(content);
        OptimisticLock.check(mapper.update(id, content.name(), content.manufacturer(), content.supplier(), content.contact(), active,
                version, actorId));
        // 更新後才檢查：已持有這家廠商，同時新增的製造商料號或報價會等待
        if (!content.manufacturer() && mapper.usedAsManufacturer(id)) {
            throw ApiException.invalid("manufacturer", "in_use", "已有零件使用這家製造商的料號，不能取消。不再使用時請停用廠商");
        }
        if (!content.supplier() && mapper.usedAsSupplier(id)) {
            throw ApiException.invalid("supplier", "in_use", "已有這家供應商的報價，不能取消。不再使用時請停用廠商");
        }
        Company after = get(id);
        audit.recordUpdate(actorId, target(after), snapshot(before), snapshot(after));
        search.refresh(SearchKind.SUPPLIER, id);
        if (!before.name().equals(after.name())) {
            mapper.findPartIds(id).forEach(part -> search.refresh(SearchKind.PART, part));
        }
        return after;
    }

    /** 供新的製造商料號或報價選用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public Company require(long id, Role role) {
        boolean manufacturer = role == Role.MANUFACTURER;
        String field = manufacturer ? "manufacturerId" : "supplierId";
        Company c = mapper.hold(id);
        if (c == null || !c.active()) {
            throw ApiException.invalid(field, "company_unavailable", "這家廠商不存在或已停用");
        }
        if (manufacturer ? !c.manufacturer() : !c.supplier()) {
            throw ApiException.invalid(field, "company_wrong_kind",
                    c.name() + " 沒有標示為" + (manufacturer ? "製造商" : "供應商") + "，請先到廠商頁修改");
        }
        return c;
    }

    private static void requireKind(CompanyContent content) {
        if (!content.manufacturer() && !content.supplier()) {
            throw ApiException.invalid("manufacturer", "kind_required", "請至少選擇製造商或供應商其中一種");
        }
    }

    private static Map<String, Object> snapshot(Company c) {
        return Map.of("code", c.code(), "name", c.name(), "manufacturer", c.manufacturer(), "supplier", c.supplier(),
                "contact", c.contact(), "active", c.active());
    }

    private static AuditService.Target target(Company c) {
        return new AuditService.Target(AuditSubject.SUPPLIER, c.id(), c.code());
    }
}
