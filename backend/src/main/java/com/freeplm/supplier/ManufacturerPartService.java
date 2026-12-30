package com.freeplm.supplier;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.part.DuplicateService;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.supplier.CompanyMapper.Role;
import com.freeplm.supplier.ManufacturerPartMapper.Mpn;
import com.freeplm.supplier.ManufacturerPartMapper.PartHead;
import com.freeplm.supplier.ManufacturerPartMapper.Quote;
import com.freeplm.supplier.ManufacturerPartMapper.QuoteContent;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 外購零件的製造商料號與報價。採購維護內容，核准與停用只能由品保執行；異動都記錄在零件的歷程。 */
@Service
class ManufacturerPartService {

    record MpnView(Mpn mpn, List<Quote> quotes) {
    }

    /** canManage 為可以維護內容，canApprove 為可以核准與停用。自製零件不能新增。 */
    record PartMpns(List<MpnView> items, boolean purchased, boolean canManage, boolean canApprove) {
    }

    private final ManufacturerPartMapper mapper;
    private final CompanyService companies;
    private final DuplicateService duplicates;
    private final TransactionLock locks;
    private final AuditService audit;
    private final SearchIndex search;

    ManufacturerPartService(ManufacturerPartMapper mapper, CompanyService companies, DuplicateService duplicates,
            TransactionLock locks, AuditService audit, SearchIndex search) {
        this.mapper = mapper;
        this.companies = companies;
        this.duplicates = duplicates;
        this.locks = locks;
        this.audit = audit;
        this.search = search;
    }

    @Transactional(readOnly = true)
    public PartMpns get(long partId, CurrentUser me) {
        PartHead part = mapper.findPart(partId, BusinessDate.today());
        if (part == null) {
            throw ApiException.notFound("零件");
        }
        List<Quote> quotes = mapper.findQuotes(partId, BusinessDate.today());
        return new PartMpns(mapper.findByPart(partId).stream()
                .map(m -> new MpnView(m, quotes.stream().filter(q -> q.manufacturerPartId() == m.id()).toList())).toList(),
                part.purchased(), me.has(Permission.SUPPLIER_MANAGE), me.has(Permission.MANUFACTURER_PART_APPROVE));
    }

    // ---- 製造商料號 ----

    @Transactional
    public PartMpns add(long partId, long manufacturerId, String mpn, Integer priority, CurrentUser me) {
        locks.exclusive(Scope.PART_IDENTITY);
        PartHead part = lockPart(partId);
        if (!part.purchased()) {
            throw ApiException.conflict("part_not_purchased", part.partNumber() + " 是自製零件，製造商料號只適用於外購零件");
        }
        if (part.obsolete()) {
            throw ApiException.conflict("part_obsolete", part.partNumber() + " 已停用，不能新增製造商料號");
        }
        companies.require(manufacturerId, Role.MANUFACTURER);
        requireFree(partId, manufacturerId, mpn, null);
        Mpn created = mapper.findById(mapper.insert(partId, manufacturerId, mpn.strip(), priority, me.id()));
        duplicates.requireMpnAllowed(partId, part.createdBy(), me.id());
        audit.record(me.id(), AuditAction.UPDATE, target(part), null, snapshot(created), null);
        search.refresh(SearchKind.PART, partId);
        return get(partId, me);
    }

    @Transactional
    public PartMpns update(long id, long manufacturerId, String mpn, int priority, int version, CurrentUser me) {
        locks.exclusive(Scope.PART_IDENTITY);
        Mpn before = require(id);
        PartHead part = lockPart(before.partId());
        boolean replaced = manufacturerId != before.manufacturerId() || !mpn.strip().equals(before.mpn());
        if (replaced) {
            requireEvaluating(before, "改成其他料號會略過品保的核准，請另外新增製造商料號");
            if (manufacturerId != before.manufacturerId()) {
                companies.require(manufacturerId, Role.MANUFACTURER);
            }
            requireFree(before.partId(), manufacturerId, mpn, id);
        }
        OptimisticLock.check(mapper.update(id, manufacturerId, mpn.strip(), priority, version, me.id()));
        if (replaced) {
            duplicates.requireMpnAllowed(before.partId(), part.createdBy(), me.id());
        }
        Mpn after = require(id);
        if (!snapshot(before).equals(snapshot(after))) {
            audit.record(me.id(), AuditAction.UPDATE, target(part), snapshot(before), snapshot(after), null);
        }
        search.refresh(SearchKind.PART, before.partId());
        return get(before.partId(), me);
    }

    /** 刪除輸入錯誤的料號。品保處理過的只能停用，以保留依據。 */
    @Transactional
    public PartMpns delete(long id, int version, CurrentUser me) {
        Mpn mpn = require(id);
        PartHead part = lockPart(mpn.partId());
        requireEvaluating(mpn, "不再使用時請由品保停用");
        OptimisticLock.check(mapper.delete(id, version));
        audit.record(me.id(), AuditAction.UPDATE, target(part), snapshot(mpn), null, null);
        search.refresh(SearchKind.PART, mpn.partId());
        return get(mpn.partId(), me);
    }

    /** 品保核准或停用。 */
    @Transactional
    public PartMpns changeStatus(long id, MpnStatus status, String reason, int version, CurrentUser me) {
        Mpn before = require(id);
        if (status == MpnStatus.EVALUATING || status == before.status()) {
            throw ApiException.invalid("status", "invalid_status", before.text() + " 目前為" + before.status().label() + "，不能改為" + status.label());
        }
        OptimisticLock.check(mapper.updateStatus(id, status, reason.strip(), version, me.id()));
        Mpn after = require(id);
        audit.record(me.id(), AuditAction.STATE_CHANGED, target(mapper.findPart(before.partId(), BusinessDate.today())),
                snapshot(before), snapshot(after), reason.strip());
        return get(before.partId(), me);
    }

    private void requireFree(long partId, long manufacturerId, String mpn, Long exceptId) {
        if (mapper.exists(partId, manufacturerId, mpn, exceptId)) {
            throw ApiException.invalid("mpn", "duplicate_mpn", "這個零件已經有相同的製造商料號");
        }
    }

    private static void requireEvaluating(Mpn mpn, String hint) {
        if (mpn.status() != MpnStatus.EVALUATING) {
            throw ApiException.conflict("mpn_decided", mpn.text() + " " + mpn.status().label() + "，不能修改或刪除。" + hint);
        }
    }

    private Mpn require(long id) {
        Mpn m = mapper.findById(id);
        if (m == null) {
            throw ApiException.notFound("製造商料號");
        }
        return m;
    }

    private PartHead lockPart(long id) {
        PartHead part = mapper.lockPart(id, BusinessDate.today());
        if (part == null) {
            throw ApiException.notFound("零件");
        }
        return part;
    }

    private static Map<String, Object> snapshot(Mpn m) {
        return Map.of("manufacturerPart", m.text(), "approvalStatus", m.status().label(), "priority", m.priority());
    }

    private static AuditService.Target target(PartHead p) {
        return new AuditService.Target(AuditSubject.PART, p.id(), p.partNumber());
    }

    // ---- 報價 ----

    @Transactional
    public PartMpns addQuote(long mpnId, QuoteContent content, CurrentUser me) {
        Mpn mpn = require(mpnId);
        if (mpn.status() == MpnStatus.DISABLED) {
            throw ApiException.conflict("mpn_disabled", mpn.text() + " 已停用，不能新增報價");
        }
        check(content);
        companies.require(content.supplierId(), Role.SUPPLIER);
        Quote created = quote(mapper.insertQuote(mpnId, content, me.id()));
        return recordQuote(mpn, null, created, me);
    }

    @Transactional
    public PartMpns updateQuote(long id, QuoteContent content, int version, CurrentUser me) {
        Quote before = quote(id);
        check(content);
        if (content.supplierId() != before.supplierId()) {
            companies.require(content.supplierId(), Role.SUPPLIER);
        }
        OptimisticLock.check(mapper.updateQuote(id, content, version, me.id()));
        return recordQuote(require(before.manufacturerPartId()), before, quote(id), me);
    }

    @Transactional
    public PartMpns deleteQuote(long id, int version, CurrentUser me) {
        Quote before = quote(id);
        OptimisticLock.check(mapper.deleteQuote(id, version));
        return recordQuote(require(before.manufacturerPartId()), before, null, me);
    }

    private PartMpns recordQuote(Mpn mpn, Quote before, Quote after, CurrentUser me) {
        if (before == null || after == null || !before.text().equals(after.text())) {
            audit.record(me.id(), AuditAction.UPDATE, target(mapper.findPart(mpn.partId(), BusinessDate.today())),
                    snapshot(mpn, before), snapshot(mpn, after), null);
        }
        return get(mpn.partId(), me);
    }

    private static Map<String, Object> snapshot(Mpn mpn, Quote q) {
        return q == null ? null : Map.of("manufacturerPart", mpn.text(), "quote", q.text());
    }

    private static void check(QuoteContent c) {
        if (c.validTo() != null && c.validTo().isBefore(c.validFrom())) {
            throw ApiException.invalid("validTo", "invalid_period", "結束日不能早於開始日");
        }
    }

    private Quote quote(long id) {
        Quote q = mapper.findQuote(id, BusinessDate.today());
        if (q == null) {
            throw ApiException.notFound("報價");
        }
        return q;
    }
}
