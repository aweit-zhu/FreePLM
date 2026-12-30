package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeService.AttributeField;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.NumberSequence;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.common.TransactionLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.part.DuplicateMapper.Match;
import com.freeplm.part.DuplicateService.Content;
import com.freeplm.part.DuplicateService.DuplicateView;
import com.freeplm.part.MasterDataMapper.Category;
import com.freeplm.part.PartMapper.Part;
import com.freeplm.part.PartMapper.PartFilter;
import com.freeplm.part.PartMapper.PartRow;
import com.freeplm.part.PartMapper.PartScope;
import com.freeplm.part.PartMapper.PartSource;
import com.freeplm.part.PartMapper.ProductRef;
import com.freeplm.part.PartMapper.Revision;
import com.freeplm.part.PartMapper.RevisionState;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;

/** 零件主檔與版次、歸屬，以及產品的成品料號。 */
@Service
class PartService {

    /** 可編輯的內容。attributes 以屬性 id 為鍵，為 null 時不修改。 */
    record PartContent(long categoryId, long uomId, PartScope scope, Set<Long> productIds, String name,
            String specification, PartSource source, Map<Long, String> attributes) {

        PartContent {
            productIds = productIds == null ? Set.of() : productIds;
            name = name.strip();
            specification = Texts.orEmpty(specification);
        }

        Content toCompare(Long partId) {
            return new Content(partId, categoryId, name, specification);
        }
    }

    /** revisions 由新到舊；itemOf 為以此零件作為成品的產品。 */
    record PartDetail(Part part, List<ProductRef> products, List<Revision> revisions, List<AttributeField> attributes,
            ProductRef itemOf, boolean canEdit, boolean canDelete, boolean canChangeScope) {
    }

    record ProductItems(List<ProductRef> items, boolean canManage) {
    }

    private static final Map<PartScope, String> SCOPE_LABELS = Map.of(PartScope.COMMON, "共用", PartScope.DEDICATED, "產品專用");
    private static final Map<PartSource, String> SOURCE_LABELS = Map.of(PartSource.MAKE, "自製", PartSource.BUY, "外購");

    private final PartMapper mapper;
    private final MasterDataService masterData;
    private final DuplicateService duplicates;
    private final AttributeService attributes;
    private final EditScopePolicy policy;
    private final NumberSequence numbers;
    private final TransactionLock locks;
    private final AuditService audit;

    PartService(PartMapper mapper, MasterDataService masterData, DuplicateService duplicates,
            AttributeService attributes, EditScopePolicy policy, NumberSequence numbers, TransactionLock locks,
            AuditService audit) {
        this.mapper = mapper;
        this.masterData = masterData;
        this.duplicates = duplicates;
        this.attributes = attributes;
        this.policy = policy;
        this.numbers = numbers;
        this.locks = locks;
        this.audit = audit;
    }

    // ---- 查詢 ----

    @Transactional(readOnly = true)
    public PageResult<PartRow> find(PartFilter filter, PageQuery page) {
        LocalDate today = BusinessDate.today();
        PartFilter f = new PartFilter(Texts.orNull(filter.keyword()), filter.categoryId(), filter.source(),
                filter.scope(), filter.productId(), Texts.orNull(filter.state()));
        return PageResult.of(mapper.find(f, today, page.size(), page.offset()), mapper.count(f, today), page);
    }

    @Transactional(readOnly = true)
    public PartDetail get(long id, CurrentUser me) {
        Part part = require(id);
        List<ProductRef> products = mapper.findProducts(id);
        List<Revision> revisions = mapper.findRevisions(id, BusinessDate.today());
        boolean editable = policy.canEdit(me, Permission.PART_EDIT, ids(products));
        boolean released = everReleased(revisions);
        return new PartDetail(part, products, revisions,
                attributes.fields(AttributeTarget.PART, part.categoryId(),
                        revisions.stream().map(Revision::attributes).toList()),
                mapper.findItemProduct(id), editable && revisions.get(0).state() == RevisionState.DRAFT,
                editable && !released, released && me.has(Permission.PART_CHANGE_SCOPE));
    }

    /** 指定日期的現行版次：生效日不晚於該日的最新已發行版次。 */
    @Transactional(readOnly = true)
    public Revision currentRevision(long id, LocalDate date) {
        require(id);
        return mapper.findRevisions(id, date).stream().filter(r -> r.state() == RevisionState.CURRENT).findFirst()
                .orElseThrow(() -> ApiException.notFound("這個日期的現行版次"));
    }

    // ---- 建立、編輯、刪除 ----

    @Transactional
    public PartDetail create(String partNumber, PartContent content, CurrentUser me) {
        requireScope(content.scope(), content.productIds());
        policy.requireEdit(me, Permission.PART_EDIT, content.productIds());
        locks.exclusive(Scope.PART_IDENTITY);
        Category category = masterData.categoryForPart(content.categoryId(), null);
        masterData.uomForPart(content.uomId(), null);
        List<Long> waivers = duplicates.requireAllowed(content.toCompare(null), me.id(), me.id());
        var values = attributes.merge(AttributeTarget.PART, content.categoryId(), content.attributes(),
                JsonNodeFactory.instance.objectNode());
        long id = mapper.insertPart(partNumber(partNumber, category), content, me.id());
        mapper.insertFirstRevision(id, content, values, me.id());
        saveProducts(id, content.productIds());
        duplicates.useWaivers(waivers, id);
        Part created = require(id);
        audit.record(me.id(), AuditAction.CREATE, target(created), null, snapshot(created), null);
        return get(id, me);
    }

    /** 直接修改草稿的內容。出庫與入庫實作後，改由入庫時呼叫。 */
    @Transactional
    public PartDetail update(long id, PartContent content, int version, CurrentUser me) {
        locks.exclusive(Scope.PART_IDENTITY);
        mapper.lockPart(id);
        Part before = require(id);
        List<Revision> revisions = mapper.findRevisions(id, BusinessDate.today());
        Set<Long> productsBefore = ids(mapper.findProducts(id));
        policy.requireEdit(me, Permission.PART_EDIT, productsBefore);
        Revision draft = requireDraft(revisions.get(0));
        if (everReleased(revisions)) {
            requireFixedFields(before, productsBefore, content);
        } else {
            requireScope(content.scope(), content.productIds());
            policy.requireEdit(me, Permission.PART_EDIT, content.productIds());
            requireStillItem(id, content.scope(), content.productIds());
        }
        masterData.categoryForPart(content.categoryId(), before.categoryId());
        masterData.uomForPart(content.uomId(), before.uomId());
        List<Long> waivers = duplicates.requireAllowed(content.toCompare(id), before.createdBy(), me.id());
        var values = attributes.merge(AttributeTarget.PART, content.categoryId(), content.attributes(), draft.attributes());
        Map<String, Object> old = snapshot(before);
        OptimisticLock.check(mapper.updatePart(id, content, version, me.id()));
        OptimisticLock.check(mapper.updateRevision(draft.id(), content, values, me.id()));
        replaceProducts(id, content.productIds());
        duplicates.useWaivers(waivers, id);
        Part after = require(id);
        audit.recordUpdate(me.id(), target(after), old, snapshot(after));
        return get(id, me);
    }

    /** BOM、文件與單據以外鍵引用零件；未逐一列出的引用由資料庫拒絕。 */
    @Transactional
    public void delete(long id, int version, CurrentUser me) {
        mapper.lockPart(id);
        Part part = require(id);
        policy.requireEdit(me, Permission.PART_EDIT, ids(mapper.findProducts(id)));
        if (everReleased(mapper.findRevisions(id, BusinessDate.today()))) {
            throw ApiException.conflict("part_released", "零件已經發行過，不能刪除，只能透過變更單據停用");
        }
        ProductRef itemOf = mapper.findItemProduct(id);
        if (itemOf != null) {
            throw ApiException.conflict("in_use", "零件仍被使用，不能刪除：" + itemOf.code() + " 的成品料號");
        }
        Map<String, Object> old = snapshot(part);
        mapper.deleteProducts(id);
        mapper.deleteRevisions(id);
        try {
            OptimisticLock.check(mapper.deletePart(id, version));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("in_use", "零件仍被其他資料使用，不能刪除");
        }
        audit.record(me.id(), AuditAction.DELETE, target(part), old, null, null);
    }

    private String partNumber(String requested, Category category) {
        if (Texts.orNull(requested) != null) {
            String number = Texts.code(requested);
            if (mapper.partNumberExists(number)) {
                throw ApiException.invalid("partNumber", "duplicate_number", "料號 " + number + " 已被使用");
            }
            return number;
        }
        String number;
        do {
            number = "%s-%06d".formatted(category.code(), numbers.next("PART-" + category.id()));
        } while (mapper.partNumberExists(number));
        return number;
    }

    private static Revision requireDraft(Revision latest) {
        if (latest.state() == RevisionState.IN_REVIEW) {
            throw ApiException.conflict("revision_in_review", latest.rev() + " 版正在審核，不能修改");
        }
        if (latest.released()) {
            throw ApiException.conflict("revision_released",
                    latest.rev() + " 版已發行，不能直接修改。請以 Item Change 改版；與量產產品有關時，須先提出 ECR");
        }
        return latest;
    }

    /** 發行後固定在主檔的內容，改版時也不能修改。 */
    private static void requireFixedFields(Part part, Set<Long> productIds, PartContent content) {
        if (content.uomId() != part.uomId()) {
            throw ApiException.invalid("uomId", "uom_fixed", "零件發行後不能變更單位，請建立新料號");
        }
        if (content.categoryId() != part.categoryId()) {
            throw ApiException.invalid("categoryId", "category_fixed", "零件發行後不能變更分類，請建立新料號");
        }
        if (content.scope() != part.scope() || !content.productIds().equals(productIds)) {
            throw ApiException.invalid("scope", "scope_fixed", "已發行零件的歸屬須由研發主管變更");
        }
    }

    // ---- 歸屬 ----

    /** 變更已發行零件的歸屬。對 BOM 的影響於 BOM 完成後一併檢查。 */
    @Transactional
    public PartDetail changeScope(long id, PartScope scope, Set<Long> productIds, int version, CurrentUser me) {
        mapper.lockPart(id);
        Part before = require(id);
        if (!everReleased(mapper.findRevisions(id, BusinessDate.today()))) {
            throw ApiException.conflict("part_not_released", "尚未發行的零件，請在編輯零件時變更歸屬");
        }
        requireScope(scope, productIds);
        requireStillItem(id, scope, productIds);
        Map<String, Object> old = scopeSnapshot(before);
        OptimisticLock.check(mapper.updateScope(id, scope, version, me.id()));
        replaceProducts(id, productIds);
        Map<String, Object> changed = scopeSnapshot(require(id));
        if (!old.equals(changed)) {
            audit.record(me.id(), AuditAction.SCOPE_CHANGED, target(before), old, changed, null);
        }
        return get(id, me);
    }

    private static void requireScope(PartScope scope, Set<Long> productIds) {
        if (scope == PartScope.DEDICATED && productIds.isEmpty()) {
            throw ApiException.invalid("productIds", "product_required", "產品專用的零件至少需要一個適用產品");
        }
        if (scope == PartScope.COMMON && !productIds.isEmpty()) {
            throw ApiException.invalid("productIds", "product_not_allowed", "共用零件不能指定適用產品");
        }
    }

    private void requireStillItem(long partId, PartScope scope, Set<Long> productIds) {
        ProductRef itemOf = mapper.findItemProduct(partId);
        if (itemOf != null && (scope == PartScope.COMMON || !productIds.contains(itemOf.id()))) {
            throw ApiException.conflict("is_product_item", "這是 " + itemOf.code() + " 的成品料號，必須維持為該產品的專用零件");
        }
    }

    private void replaceProducts(long partId, Set<Long> productIds) {
        mapper.deleteProducts(partId);
        saveProducts(partId, productIds);
    }

    private void saveProducts(long partId, Set<Long> productIds) {
        for (long productId : new TreeSet<>(productIds)) {
            if (mapper.insertProduct(partId, productId) == 0) {
                throw ApiException.invalid("productIds", "product_not_found", "選擇的產品不存在");
            }
        }
    }

    // ---- 成品料號 ----

    @Transactional(readOnly = true)
    public ProductItems items(long productId, CurrentUser me) {
        return new ProductItems(mapper.findItems(productId), me.has(Permission.PRODUCT_MANAGE));
    }

    @Transactional
    public void addItem(long productId, long partId, CurrentUser me) {
        ProductRef product = requireProduct(productId);
        if (mapper.lockPart(partId) == null) {
            throw ApiException.invalid("partId", "part_not_found", "選擇的零件不存在");
        }
        Part part = require(partId);
        if (!ids(mapper.findProducts(partId)).contains(productId)) {
            throw ApiException.invalid("partId", "item_must_be_dedicated",
                    "成品料號須為 " + product.code() + " 的專用零件，" + part.partNumber() + " 不是");
        }
        ProductRef itemOf = mapper.findItemProduct(partId);
        if (itemOf != null) {
            throw ApiException.invalid("partId", "item_taken", part.partNumber() + " 已經是 " + itemOf.code() + " 的成品料號");
        }
        recordItems(product, me, () -> mapper.insertItem(productId, partId));
    }

    @Transactional
    public void removeItem(long productId, long partId, CurrentUser me) {
        recordItems(requireProduct(productId), me, () -> {
            if (mapper.deleteItem(productId, partId) == 0) {
                throw ApiException.notFound("成品料號");
            }
        });
    }

    private void recordItems(ProductRef product, CurrentUser me, Runnable change) {
        List<String> before = mapper.findItemNumbers(product.id());
        change.run();
        audit.recordUpdate(me.id(), new AuditService.Target(AuditSubject.PRODUCT, product.id(), product.code()),
                Map.of("items", before), Map.of("items", mapper.findItemNumbers(product.id())));
    }

    private ProductRef requireProduct(long id) {
        ProductRef product = mapper.holdProduct(id);
        if (product == null) {
            throw ApiException.notFound("產品");
        }
        return product;
    }

    // ---- 一料多號 ----

    /** 建立或編輯前，列出相同與相似的零件。 */
    @Transactional(readOnly = true)
    public List<Match> findDuplicates(Content content) {
        return duplicates.find(content);
    }

    @Transactional(readOnly = true)
    public DuplicateView duplicates(long id) {
        return duplicates.view(latestContent(require(id)));
    }

    /** 填寫與相似零件並存的理由。 */
    @Transactional
    public DuplicateView explainDuplicates(long id, Set<Long> otherIds, String reason, CurrentUser me) {
        mapper.lockPart(id);
        Part part = require(id);
        policy.requireEdit(me, Permission.PART_EDIT, ids(mapper.findProducts(id)));
        requireDraft(mapper.findRevisions(id, BusinessDate.today()).get(0));
        List<String> numbers = duplicates.explain(latestContent(part), otherIds, reason.strip(), me.id());
        audit.record(me.id(), AuditAction.DUPLICATE_EXPLAINED, target(part), null, Map.of("similarPart", numbers),
                reason.strip());
        return duplicates(id);
    }

    @Transactional
    public DuplicateView waiveDuplicate(long id, long userId, String reason, CurrentUser me) {
        Part part = require(id);
        String grantedTo = duplicates.waive(part, userId, reason.strip(), me);
        audit.record(me.id(), AuditAction.DUPLICATE_WAIVED, target(part), null, Map.of("grantedTo", grantedTo),
                reason.strip());
        return duplicates(id);
    }

    /** 送簽時的檢查：一料多號與必填的自訂屬性。 */
    @Transactional(readOnly = true)
    public List<FieldError> findSubmitProblems(long id) {
        Part part = require(id);
        List<FieldError> problems = new ArrayList<>();
        duplicates.findProblems(latestContent(part))
                .forEach(p -> problems.add(new FieldError(null, p.code(), part.partNumber() + " " + p.message())));
        attributes.missingRequired(AttributeTarget.PART, part.categoryId(), latest(id).attributes())
                .forEach(label -> problems.add(new FieldError(null, "attribute_required",
                        part.partNumber() + " 未填寫「" + label + "」")));
        return problems;
    }

    private Content latestContent(Part part) {
        Revision latest = latest(part.id());
        return new Content(part.id(), part.categoryId(), latest.name(), latest.specification());
    }

    // ---- 共用 ----

    private Part require(long id) {
        Part p = mapper.findPart(id, BusinessDate.today());
        if (p == null) {
            throw ApiException.notFound("零件");
        }
        return p;
    }

    private Revision latest(long id) {
        return mapper.findRevisions(id, BusinessDate.today()).get(0);
    }

    private static boolean everReleased(List<Revision> revisions) {
        return revisions.stream().anyMatch(Revision::released);
    }

    private static Set<Long> ids(List<ProductRef> products) {
        return products.stream().map(ProductRef::id).collect(Collectors.toSet());
    }

    private static AuditService.Target target(Part p) {
        return new AuditService.Target(AuditSubject.PART, p.id(), p.partNumber());
    }

    private Map<String, Object> scopeSnapshot(Part p) {
        return Map.of("scope", SCOPE_LABELS.get(p.scope()), "products",
                mapper.findProducts(p.id()).stream().map(ProductRef::code).toList());
    }

    private Map<String, Object> snapshot(Part p) {
        Revision r = latest(p.id());
        Map<String, Object> values = new HashMap<>(scopeSnapshot(p));
        values.putAll(Map.of("partNumber", p.partNumber(), "category", p.categoryName(), "uom", p.uomCode(), "name",
                r.name(), "specification", r.specification(), "source", SOURCE_LABELS.get(r.source()), "attributes",
                attributes.describe(AttributeTarget.PART, r.attributes())));
        return values;
    }
}
