package com.freeplm.bom;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.attribute.AttributeService;
import com.freeplm.attribute.AttributeService.AttributeChange;
import com.freeplm.attribute.AttributeService.AttributeField;
import com.freeplm.attribute.AttributeTarget;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.bom.BomData.Line;
import com.freeplm.bom.BomData.Substitute;
import com.freeplm.bom.BomMapper.BomFilter;
import com.freeplm.bom.BomMapper.BomInfo;
import com.freeplm.bom.BomMapper.BomRow;
import com.freeplm.bom.BomMapper.Component;
import com.freeplm.bom.BomMapper.ParentPart;
import com.freeplm.bom.BomMapper.RevisionRow;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.common.Texts;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.part.PartScopeValidator;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Status;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** BOM 的建立、查詢與明細編輯。 */
@Service
public class BomService {

    /** 位號數量與用量不同的提醒，不阻擋儲存。 */
    record Warning(long partId, String message) {
    }

    /**
     * content 為指定版次的內容；出庫者查看最新版次時為工作副本。revisions 由新到舊。
     * checkout 為最新版次的出庫狀態。
     */
    record BomDetail(BomInfo bom, List<RevisionRow> revisions, long revisionId, BomData content,
            Collection<Component> components, List<Warning> warnings, Status checkout, List<AttributeField> attributes,
            List<AttributeField> lineAttributes) {
    }

    record SavedBom(int version, List<Warning> warnings) {
    }

    /** 使用者輸入的內容。attributes 以屬性 id 為鍵，為 null 時不修改。 */
    record BomInput(String description, int baseQuantity, Map<Long, String> attributes, List<LineInput> lines) {
    }

    record LineInput(int lineNo, long partId, BigDecimal quantity, String referenceDesignator,
            Map<Long, String> attributes, String remark, List<Substitute> substitutes) {
    }

    private final BomMapper mapper;
    private final BomVersionData data;
    private final VersionService versions;
    private final AttributeService attributes;
    private final PartScopeValidator scopes;
    private final EditScopePolicy policy;
    private final AuditService audit;

    BomService(BomMapper mapper, BomVersionData data, VersionService versions, AttributeService attributes,
            PartScopeValidator scopes, EditScopePolicy policy, AuditService audit) {
        this.mapper = mapper;
        this.data = data;
        this.versions = versions;
        this.attributes = attributes;
        this.scopes = scopes;
        this.policy = policy;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResult<BomRow> find(BomFilter filter, PageQuery page) {
        LocalDate today = BusinessDate.today();
        BomFilter f = new BomFilter(Texts.orNull(filter.keyword()), Texts.orNull(filter.state()), filter.checkedOut());
        return PageResult.of(mapper.find(f, today, page.size(), page.offset()), mapper.count(f, today), page);
    }

    /** revisionId 省略時為最新版次。 */
    @Transactional(readOnly = true)
    public BomDetail get(long id, Long revisionId, CurrentUser me) {
        BomInfo bom = require(id);
        List<RevisionRow> revisions = mapper.findRevisions(id, BusinessDate.today());
        long latest = revisions.get(0).id();
        long selected = revisionId == null ? latest : revisionId;
        if (revisions.stream().noneMatch(r -> r.id() == selected)) {
            throw ApiException.notFound("BOM 版次");
        }
        Status checkout = versions.status(VersionKind.BOM, latest, me);
        BomData content = selected == latest && checkout.workingCopy() != null ? data.parse(checkout.workingCopy())
                : data.load(selected);
        return new BomDetail(bom, revisions, selected, content, data.components(content.componentIds()).values(),
                warnings(content), checkout, attributes.fields(AttributeTarget.BOM, null, List.of(content.attributes())),
                attributes.fields(AttributeTarget.BOM_LINE, null, content.lines().stream().map(Line::attributes).toList()));
    }

    /** 為自製零件建立 BOM 草稿 A.1，零件版次不變。 */
    @Transactional
    public BomDetail create(long partId, CurrentUser me) {
        if (mapper.lockPart(partId) == null) {
            throw ApiException.notFound("零件");
        }
        ParentPart part = mapper.findParent(partId);
        policy.requireEdit(me, Permission.PART_EDIT, scopes.find(List.of(partId)).get(partId).productIds());
        if (part.bomId() != null) {
            throw ApiException.conflict("bom_exists", part.partNumber() + " 已經有 BOM");
        }
        if (!"MAKE".equals(part.source())) {
            throw ApiException.conflict("not_made", part.partNumber() + " 是外購零件，只有自製零件可以建立 BOM");
        }
        if (part.obsoleteFrom() != null) {
            throw ApiException.conflict("part_obsolete", part.partNumber() + " 已停用或已排定停用，不能建立 BOM");
        }
        long id = mapper.insertBom(partId, me.id());
        long revisionId = mapper.insertFirstRevision(id, me.id());
        versions.recordFirst(VersionKind.BOM, revisionId, "建立", me.id());
        audit.record(me.id(), AuditAction.CREATE, new AuditService.Target(AuditSubject.BOM, id, part.partNumber()), null,
                Map.of("partNumber", part.partNumber(), "version", "A.1"), null);
        return get(id, null, me);
    }

    /** 零件的 BOM；尚無 BOM 的自製零件會先建立 A.1。 */
    @Transactional
    public long ensure(long partId, CurrentUser me) {
        ParentPart part = mapper.findParent(partId);
        return part != null && part.bomId() != null ? part.bomId() : create(partId, me).bom().id();
    }

    /** 儲存出庫者的工作副本，並回傳提醒。有任何錯誤時整份不儲存。 */
    @Transactional
    public SavedBom saveWorkingCopy(long id, BomInput input, int version, CurrentUser me) {
        require(id);
        long revisionId = mapper.findRevisions(id, BusinessDate.today()).get(0).id();
        List<Warning> warnings = new ArrayList<>();
        int saved = versions.save(VersionKind.BOM, revisionId, version, me, current -> {
            List<FieldError> errors = new ArrayList<>();
            BomData merged = merge(input, data.parse(current), errors);
            errors.addAll(data.findProblems(revisionId, merged));
            BomVersionData.requireValid(errors);
            warnings.addAll(warnings(merged));
            return data.toJson(merged);
        });
        return new SavedBom(saved, warnings);
    }

    /** 明細的自訂屬性以子零件對應原本的內容，因此調整項次時會保留。 */
    private BomData merge(BomInput input, BomData current, List<FieldError> errors) {
        JsonNode bomAttributes = attributes.merge(AttributeTarget.BOM, null,
                List.of(new AttributeChange("", input.attributes(), current.attributes())), errors).get(0);
        Map<Long, JsonNode> previous = current.lines().stream()
                .collect(Collectors.toMap(Line::partId, Line::attributes, (a, b) -> a));
        List<LineInput> lines = input.lines().stream().sorted(Comparator.comparingInt(LineInput::lineNo)).toList();
        List<AttributeChange> changes = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            changes.add(new AttributeChange("lines[" + i + "].", lines.get(i).attributes(),
                    previous.getOrDefault(lines.get(i).partId(), JsonNodeFactory.instance.objectNode())));
        }
        List<JsonNode> values = attributes.merge(AttributeTarget.BOM_LINE, null, changes, errors);
        List<Line> merged = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            LineInput l = lines.get(i);
            merged.add(new Line(l.lineNo(), l.partId(), l.quantity(), l.referenceDesignator(), values.get(i), l.remark(),
                    l.substitutes()));
        }
        return new BomData(input.description(), input.baseQuantity(), bomAttributes, merged);
    }

    private static List<Warning> warnings(BomData content) {
        List<Warning> warnings = new ArrayList<>();
        for (Line l : content.lines()) {
            int count = ReferenceDesignators.count(l.referenceDesignator());
            if (count > 0 && l.quantity().compareTo(BigDecimal.valueOf(count)) != 0) {
                warnings.add(new Warning(l.partId(), "位號有 " + count + " 個，但用量為 " + l.quantity().toPlainString()));
            }
        }
        return warnings;
    }

    private BomInfo require(long id) {
        BomInfo bom = mapper.findBom(id, BusinessDate.today());
        if (bom == null) {
            throw ApiException.notFound("BOM");
        }
        return bom;
    }
}
