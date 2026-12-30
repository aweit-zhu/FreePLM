package com.freeplm.part;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.OptimisticLock;
import com.freeplm.common.TransactionLock.Scope;
import com.freeplm.common.TransactionLock;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.part.DuplicateService.Content;
import com.freeplm.part.MasterDataMapper.Category;
import com.freeplm.part.PartMapper.DataRow;
import com.freeplm.part.PartMapper.HeadRow;
import com.freeplm.part.PartMapper.Part;
import com.freeplm.part.PartMapper.PartScope;
import com.freeplm.part.PartMapper.PartSource;
import com.freeplm.part.PartMapper.ProductRef;
import com.freeplm.part.PartMapper.Revision;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionedData;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 零件的出庫與入庫內容。未發行零件的分類、單位與歸屬也一併保存；發行後固定在主檔。 */
@Component
class PartVersionData implements VersionedData {

    private static final Map<PartScope, String> SCOPE_LABELS = Map.of(PartScope.COMMON, "共用", PartScope.DEDICATED, "產品專用");
    private static final Map<PartSource, String> SOURCE_LABELS = Map.of(PartSource.MAKE, "自製", PartSource.BUY, "外購");
    private static final String DELETED = "（已刪除）";

    private final PartMapper mapper;
    private final MasterDataMapper masterDataMapper;
    private final MasterDataService masterData;
    private final DuplicateService duplicates;
    private final PartScopeValidator scopes;
    private final AttributeService attributes;
    private final EditScopePolicy policy;
    private final TransactionLock locks;
    private final JsonMapper json;

    PartVersionData(PartMapper mapper, MasterDataMapper masterDataMapper, MasterDataService masterData,
            DuplicateService duplicates, PartScopeValidator scopes, AttributeService attributes, EditScopePolicy policy,
            TransactionLock locks, JsonMapper json) {
        this.mapper = mapper;
        this.masterDataMapper = masterDataMapper;
        this.masterData = masterData;
        this.duplicates = duplicates;
        this.scopes = scopes;
        this.attributes = attributes;
        this.policy = policy;
        this.locks = locks;
        this.json = json;
    }

    @Override
    public VersionKind kind() {
        return VersionKind.PART;
    }

    @Override
    public Permission permission() {
        return Permission.PART_EDIT;
    }

    @Override
    public void lockForCheckin() {
        locks.exclusive(Scope.PART_IDENTITY);
        locks.exclusive(Scope.BOM_STRUCTURE);
    }

    @Override
    public Head find(long revisionId, boolean lock) {
        if (lock) {
            mapper.lockPartOfRevision(revisionId);
        }
        HeadRow r = mapper.findHead(revisionId);
        return r == null ? null : new Head(revisionId, r.partId(), r.partNumber(), r.rev(), r.iterationNo(), r.status(),
                productIds(r.partId()));
    }

    @Override
    public JsonNode read(long revisionId) {
        return toJson(mapper.findData(revisionId).with(productIds(mapper.findHead(revisionId).partId())));
    }

    /** 發行後歸屬由研發主管直接變更主檔，因此以主檔為準。 */
    @Override
    public JsonNode refresh(long revisionId, JsonNode working) {
        if (!mapper.everReleased(mapper.findHead(revisionId).partId())) {
            return working;
        }
        return toJson(parse(working).withMaster(parse(read(revisionId))));
    }

    @Override
    public void apply(Head head, JsonNode content, CurrentUser me) {
        PartData data = parse(content);
        Part part = mapper.findPart(head.subjectId(), BusinessDate.today());
        check(part, data, me);
        List<Long> waivers = duplicates.requireAllowed(
                new Content(part.id(), data.categoryId(), data.name(), data.specification()), part.createdBy(), me.id());
        OptimisticLock.check(mapper.updatePart(part.id(), data, me.id()));
        OptimisticLock.check(mapper.updateRevision(head.revisionId(), data, me.id()));
        mapper.deleteProducts(part.id());
        saveProducts(part.id(), data.productIds());
        duplicates.useWaivers(waivers, part.id());
    }

    @Override
    public long insertNext(long fromRevisionId, String rev, int revSeq, long actorId) {
        return mapper.insertNextRevision(fromRevisionId, rev, revSeq, actorId);
    }

    /** 一料多號與必填的自訂屬性。 */
    @Override
    public List<FieldError> findSubmitProblems(long revisionId, boolean checkRequired) {
        HeadRow head = mapper.findHead(revisionId);
        DataRow d = mapper.findData(revisionId);
        List<FieldError> problems = new ArrayList<>();
        duplicates.findProblems(new Content(head.partId(), d.categoryId(), d.name(), d.specification()))
                .forEach(p -> problems.add(new FieldError(null, p.code(), head.partNumber() + " " + p.message())));
        if (checkRequired) {
            attributes.missingRequired(AttributeTarget.PART, d.categoryId(), d.attributes())
                    .forEach(label -> problems.add(new FieldError(null, "attribute_required",
                            head.partNumber() + " 未填寫「" + label + "」")));
        }
        return problems;
    }

    /** 編輯與入庫共用的檢查。一料多號只在入庫時檢查，編輯時由畫面提醒。 */
    void check(Part part, PartData data, CurrentUser me) {
        Set<Long> products = new HashSet<>(data.productIds());
        if (mapper.everReleased(part.id())) {
            requireFixedFields(part, data, products);
        } else {
            requireScope(data.scope(), products);
            policy.requireEdit(me, Permission.PART_EDIT, products);
            requireStillItem(part.id(), data.scope(), products);
            scopes.requireScopeChange(part.id(), products);
        }
        masterData.categoryForPart(data.categoryId(), part.categoryId());
        masterData.uomForPart(data.uomId(), part.uomId());
    }

    /** 發行後固定在主檔的內容，改版時也不能修改。 */
    private void requireFixedFields(Part part, PartData data, Set<Long> products) {
        if (data.uomId() != part.uomId()) {
            throw ApiException.invalid("uomId", "uom_fixed", "零件發行後不能變更單位，請建立新料號");
        }
        if (data.categoryId() != part.categoryId()) {
            throw ApiException.invalid("categoryId", "category_fixed", "零件發行後不能變更分類，請建立新料號");
        }
        if (data.scope() != part.scope() || !products.equals(productIds(part.id()))) {
            throw ApiException.invalid("scope", "scope_fixed", "已發行零件的歸屬須由研發主管變更");
        }
    }

    static void requireScope(PartScope scope, Set<Long> productIds) {
        if (scope == PartScope.DEDICATED && productIds.isEmpty()) {
            throw ApiException.invalid("productIds", "product_required", "產品專用的零件至少需要一個適用產品");
        }
        if (scope == PartScope.COMMON && !productIds.isEmpty()) {
            throw ApiException.invalid("productIds", "product_not_allowed", "共用零件不能指定適用產品");
        }
    }

    void requireStillItem(long partId, PartScope scope, Set<Long> productIds) {
        ProductRef itemOf = mapper.findItemProduct(partId);
        if (itemOf != null && (scope == PartScope.COMMON || !productIds.contains(itemOf.id()))) {
            throw ApiException.conflict("is_product_item", "這是 " + itemOf.code() + " 的成品料號，必須維持為該產品的專用零件");
        }
    }

    void saveProducts(long partId, Collection<Long> productIds) {
        for (long productId : new TreeSet<>(productIds)) {
            if (mapper.insertProduct(partId, productId) == 0) {
                throw ApiException.invalid("productIds", "product_not_found", "選擇的產品不存在");
            }
        }
    }

    // ---- 比對與稽核 ----

    /** 舊的小版本可能使用已經刪除的分類或單位。 */
    @Override
    public Description describe(JsonNode content) {
        PartData d = parse(content);
        Category category = masterDataMapper.findCategory(d.categoryId());
        Uom uom = masterDataMapper.findUom(d.uomId());
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("名稱", d.name());
        fields.put("規格", d.specification().isEmpty() ? null : d.specification());
        fields.put("來源", SOURCE_LABELS.get(d.source()));
        fields.put("分類", category == null ? DELETED : category.name());
        fields.put("單位", uom == null ? DELETED : uom.code());
        fields.put("歸屬", SCOPE_LABELS.get(d.scope()));
        fields.put("適用產品", d.productIds().isEmpty() ? null : String.join("、", mapper.findProductCodes(d.productIds())));
        fields.putAll(attributes.describe(AttributeTarget.PART, d.attributes()));
        return new Description(fields, List.of());
    }

    @Override
    public AuditService.Target auditTarget(Head head) {
        return new AuditService.Target(AuditSubject.PART, head.subjectId(), head.number());
    }

    @Override
    public Map<String, Object> auditValues(Head head) {
        return snapshot(mapper.findPart(head.subjectId(), BusinessDate.today()));
    }

    Map<String, Object> scopeSnapshot(Part p) {
        return Map.of("scope", SCOPE_LABELS.get(p.scope()), "products",
                mapper.findProducts(p.id()).stream().map(ProductRef::code).toList());
    }

    /** 匯入的零件，內容與 {@link #snapshot(Part)} 相同。 */
    Map<String, Object> snapshot(String partNumber, PartData d, String category, String uom, List<String> products) {
        return Map.of("scope", SCOPE_LABELS.get(d.scope()), "products", products, "partNumber", partNumber, "category", category,
                "uom", uom, "name", d.name(), "specification", d.specification(), "source", SOURCE_LABELS.get(d.source()),
                "attributes", attributes.describe(AttributeTarget.PART, d.attributes()));
    }

    Map<String, Object> snapshot(Part p) {
        Revision r = mapper.findRevisions(p.id(), BusinessDate.today()).get(0);
        Map<String, Object> values = new HashMap<>(scopeSnapshot(p));
        values.putAll(Map.of("partNumber", p.partNumber(), "category", p.categoryName(), "uom", p.uomCode(), "name",
                r.name(), "specification", r.specification(), "source", SOURCE_LABELS.get(r.source()), "attributes",
                attributes.describe(AttributeTarget.PART, r.attributes())));
        return values;
    }

    // ---- 共用 ----

    PartData parse(JsonNode content) {
        return json.treeToValue(content, PartData.class);
    }

    JsonNode toJson(PartData data) {
        return json.valueToTree(data);
    }

    private Set<Long> productIds(long partId) {
        return mapper.findProducts(partId).stream().map(ProductRef::id).collect(Collectors.toSet());
    }
}
