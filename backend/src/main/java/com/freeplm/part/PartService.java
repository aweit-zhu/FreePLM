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
import com.freeplm.excel.ExcelWriter;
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
import com.freeplm.part.PartStructureMapper.OwnBom;
import com.freeplm.search.SearchIndex;
import com.freeplm.search.SearchKind;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Status;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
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

        PartData toData(JsonNode attributes) {
            return new PartData(categoryId, uomId, scope, List.copyOf(productIds), name, specification, source, attributes);
        }

        Content toCompare(Long partId) {
            return new Content(partId, categoryId, name, specification);
        }
    }

    /** revisions 由新到舊；itemOf 為以此零件作為成品的產品；checkout 為最新版次的出庫狀態。 */
    record PartDetail(Part part, List<ProductRef> products, List<Revision> revisions, Status checkout,
            List<AttributeField> attributes, ProductRef itemOf, Long bomId, boolean canEdit, boolean canDelete, boolean canChangeScope,
            boolean canCreateBom) {
    }

    record ProductItems(List<ProductRef> items, boolean canManage) {
    }

    private final PartMapper mapper;
    private final PartStructureMapper structure;
    private final PartVersionData data;
    private final PartScopeValidator scopes;
    private final VersionService versions;
    private final MasterDataService masterData;
    private final DuplicateService duplicates;
    private final AttributeService attributes;
    private final EditScopePolicy policy;
    private final NumberSequence numbers;
    private final TransactionLock locks;
    private final AuditService audit;
    private final SearchIndex search;

    PartService(PartMapper mapper, PartStructureMapper structure, PartVersionData data, PartScopeValidator scopes,
            VersionService versions, MasterDataService masterData, DuplicateService duplicates, AttributeService attributes,
            EditScopePolicy policy, NumberSequence numbers, TransactionLock locks,
            AuditService audit, SearchIndex search) {
        this.mapper = mapper;
        this.structure = structure;
        this.data = data;
        this.scopes = scopes;
        this.versions = versions;
        this.masterData = masterData;
        this.duplicates = duplicates;
        this.attributes = attributes;
        this.policy = policy;
        this.numbers = numbers;
        this.locks = locks;
        this.audit = audit;
        this.search = search;
    }

    // ---- 查詢 ----

    @Transactional(readOnly = true)
    public PageResult<PartRow> find(PartFilter filter, PageQuery page) {
        LocalDate today = BusinessDate.today();
        PartFilter f = normalize(filter);
        return PageResult.of(mapper.find(f, today, page.size(), page.offset()), mapper.count(f, today), page);
    }

    /** 符合條件的全部零件，條件與順序和 {@link #find} 相同。 */
    @Transactional(readOnly = true)
    public List<PartRow> findAll(PartFilter filter) {
        LocalDate today = BusinessDate.today();
        PartFilter f = normalize(filter);
        ExcelWriter.requireExportable(mapper.count(f, today));
        return mapper.find(f, today, ExcelWriter.MAX_ROWS, 0);
    }

    private static PartFilter normalize(PartFilter filter) {
        return new PartFilter(Texts.orNull(filter.keyword()), filter.categoryId(), filter.source(),
                filter.scope(), filter.productId(), filter.projectId(),
                filter.includeShared(), filter.checkedOut(), Texts.orNull(filter.state()));
    }

    @Transactional(readOnly = true)
    public PartDetail get(long id, CurrentUser me) {
        Part part = require(id);
        List<ProductRef> products = mapper.findProducts(id);
        List<Revision> revisions = mapper.findRevisions(id, BusinessDate.today());
        boolean editable = policy.canEdit(me, Permission.PART_EDIT, ids(products));
        boolean released = everReleased(revisions);
        Status checkout = versions.status(VersionKind.PART, revisions.get(0).id(), me);
        List<JsonNode> values = new ArrayList<>(revisions.stream().map(Revision::attributes).toList());
        if (checkout.workingCopy() != null) {
            values.add(checkout.workingCopy().path("attributes"));
        }
        OwnBom bom = structure.findOwnBom(id);
        return new PartDetail(part, products, revisions, checkout,
                attributes.fields(AttributeTarget.PART, part.categoryId(), values), mapper.findItemProduct(id),
                bom == null ? null : bom.id(), editable && revisions.get(0).state() == RevisionState.DRAFT,
                editable && !released, released && me.has(Permission.PART_CHANGE_SCOPE),
                editable && bom == null && part.obsoleteFrom() == null && revisions.get(0).source() == PartSource.MAKE);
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
        PartVersionData.requireScope(content.scope(), content.productIds());
        policy.requireEdit(me, Permission.PART_EDIT, content.productIds());
        locks.exclusive(Scope.PART_IDENTITY);
        Category category = masterData.categoryForPart(content.categoryId(), null);
        masterData.uomForPart(content.uomId(), null);
        List<Long> waivers = duplicates.requireAllowed(content.toCompare(null), me.id(), me.id());
        var values = attributes.merge(AttributeTarget.PART, content.categoryId(), content.attributes(),
                JsonNodeFactory.instance.objectNode());
        long id = mapper.insertPart(partNumber(partNumber, category), content, me.id());
        long revisionId = mapper.insertFirstRevision(id, content, values, me.id());
        data.saveProducts(id, content.productIds());
        duplicates.useWaivers(waivers, id);
        versions.recordFirst(VersionKind.PART, revisionId, "建立", me.id());
        Part created = require(id);
        audit.record(me.id(), AuditAction.CREATE, target(created), null, data.snapshot(created), null);
        return get(id, me);
    }

    /** 儲存出庫者的工作副本，入庫後才會寫入零件。回傳工作副本新的 version。 */
    @Transactional
    public int saveWorkingCopy(long id, PartContent content, int version, CurrentUser me) {
        Part part = require(id);
        return versions.save(VersionKind.PART, latest(id).id(), version, me, current -> {
            PartData merged = content.toData(attributes.merge(AttributeTarget.PART, content.categoryId(),
                    content.attributes(), data.parse(current).attributes()));
            data.check(part, merged, me);
            return data.toJson(merged);
        });
    }

    /** 未發行的零件連同自己的 BOM 草稿一併刪除。單據以外鍵引用零件；未逐一列出的引用由資料庫拒絕。 */
    @Transactional
    public void delete(long id, int version, CurrentUser me) {
        mapper.lockPart(id);
        Part part = require(id);
        policy.requireEdit(me, Permission.PART_EDIT, ids(mapper.findProducts(id)));
        List<Revision> revisions = mapper.findRevisions(id, BusinessDate.today());
        if (everReleased(revisions)) {
            throw ApiException.conflict("part_released", "零件已經發行過，不能刪除，只能透過變更單據停用");
        }
        ProductRef itemOf = mapper.findItemProduct(id);
        if (itemOf != null) {
            throw ApiException.conflict("in_use", "零件仍被使用，不能刪除：" + itemOf.code() + " 的成品料號");
        }
        List<String> parents = structure.findBomsUsing(id);
        if (!parents.isEmpty()) {
            throw ApiException.conflict("in_use", "零件仍被使用，不能刪除：" + String.join("、", parents) + " 的 BOM");
        }
        List<String> documents = structure.findDocuments(id);
        if (!documents.isEmpty()) {
            throw ApiException.conflict("in_use", "零件仍被使用，不能刪除：文件 " + String.join("、", documents) + " 的關聯零件");
        }
        List<String> forms = structure.findForms(id);
        if (!forms.isEmpty()) {
            throw ApiException.conflict("in_use", "零件或它的 BOM 曾加入單據，不能刪除：" + String.join("、", forms));
        }
        versions.requireNotHeldByOthers(VersionKind.PART, revisions.get(0).id(), me);
        Map<String, Object> old = data.snapshot(part);
        deleteOwnBom(part, me);
        mapper.deleteProducts(id);
        mapper.deleteRevisions(id);
        try {
            OptimisticLock.check(mapper.deletePart(id, version));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("in_use", "零件仍被其他資料使用，不能刪除");
        }
        audit.record(me.id(), AuditAction.DELETE, target(part), old, null, null);
        search.refresh(SearchKind.PART, id);
    }

    private void deleteOwnBom(Part part, CurrentUser me) {
        OwnBom bom = structure.findOwnBom(part.id());
        if (bom == null) {
            return;
        }
        if (bom.released()) {
            throw ApiException.conflict("in_use", part.partNumber() + " 的 BOM 已經發行，不能刪除");
        }
        versions.requireNotHeldByOthers(VersionKind.BOM, bom.revisionId(), me);
        structure.deleteBomRevisions(bom.id());
        structure.deleteBom(bom.id());
        audit.record(me.id(), AuditAction.DELETE, new AuditService.Target(AuditSubject.BOM, bom.id(), part.partNumber()));
        search.refresh(SearchKind.BOM, bom.id());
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
            number = number(category, numbers.next(sequence(category)));
        } while (mapper.partNumberExists(number));
        return number;
    }

    static String sequence(Category category) {
        return "PART-" + category.id();
    }

    static String number(Category category, long sequence) {
        return "%s-%06d".formatted(category.code(), sequence);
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

    // ---- 歸屬 ----

    /** 變更已發行零件的歸屬。 */
    @Transactional
    public PartDetail changeScope(long id, PartScope scope, Set<Long> productIds, int version, CurrentUser me) {
        locks.exclusive(Scope.BOM_STRUCTURE);
        mapper.lockPart(id);
        Part before = require(id);
        if (!everReleased(mapper.findRevisions(id, BusinessDate.today()))) {
            throw ApiException.conflict("part_not_released", "尚未發行的零件，請出庫後變更歸屬");
        }
        PartVersionData.requireScope(scope, productIds);
        data.requireStillItem(id, scope, productIds);
        scopes.requireScopeChange(id, productIds);
        Map<String, Object> old = data.scopeSnapshot(before);
        OptimisticLock.check(mapper.updateScope(id, scope, version, me.id()));
        mapper.deleteProducts(id);
        data.saveProducts(id, productIds);
        Map<String, Object> changed = data.scopeSnapshot(require(id));
        if (!old.equals(changed)) {
            audit.record(me.id(), AuditAction.SCOPE_CHANGED, target(before), old, changed, null);
        }
        return get(id, me);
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
}
