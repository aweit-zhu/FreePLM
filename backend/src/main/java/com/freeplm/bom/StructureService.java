package com.freeplm.bom;

import com.freeplm.bom.StructureMapper.BomSide;
import com.freeplm.bom.StructureMapper.ExpandRow;
import com.freeplm.bom.StructureMapper.ProductRef;
import com.freeplm.bom.StructureMapper.RevisionSide;
import com.freeplm.bom.StructureMapper.UsageRow;
import com.freeplm.common.ApiException;
import com.freeplm.common.BusinessDate;
import com.freeplm.version.Comparison;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 產品結構的查詢，一律採用已入庫的內容。 */
@Service
class StructureService {

    record WhereUsed(List<UsageRow> usages, List<ProductRef> products) {
    }

    /** bom 為該零件版次採用的 BOM 版次，沒有時為 null。 */
    record PartSide(String version, boolean released, LocalDate effectiveFrom, BomSide bom) {
    }

    /** bom 在兩個版次都沒有 BOM 時為 null。 */
    record PartComparison(PartSide left, PartSide right, Comparison part, Comparison bom) {
    }

    private final StructureMapper mapper;
    private final VersionService versions;

    StructureService(StructureMapper mapper, VersionService versions) {
        this.mapper = mapper;
        this.versions = versions;
    }

    /** working 為 true 時不使用 date，改採最新的已入庫版次。 */
    @Transactional(readOnly = true)
    public List<ExpandRow> expand(long partId, LocalDate date, boolean working) {
        requirePart(partId);
        return mapper.expand(partId, working || date == null ? BusinessDate.today() : date, working);
    }

    /** 包含草稿、審核中、現行與已排定生效的 BOM。受影響產品一律追溯到最上層。 */
    @Transactional(readOnly = true)
    public WhereUsed whereUsed(long partId, boolean multi) {
        requirePart(partId);
        LocalDate today = BusinessDate.today();
        return new WhereUsed(mapper.findUsages(partId, today, multi), mapper.findAffectedProducts(partId, today, true));
    }

    /** BOM 採用各零件版次生效當天有效的版次；未發行的零件版次採用最後入庫的內容。 */
    @Transactional(readOnly = true)
    public PartComparison compare(long partId, long leftId, long rightId) {
        PartSide left = side(partId, leftId);
        PartSide right = side(partId, rightId);
        Comparison bom = left.bom() == null && right.bom() == null ? null : Comparison.of(
                left.bom() == null ? null : versions.describe(VersionKind.BOM, left.bom().id()),
                right.bom() == null ? null : versions.describe(VersionKind.BOM, right.bom().id()));
        return new PartComparison(left, right, Comparison.of(versions.describe(VersionKind.PART, leftId),
                versions.describe(VersionKind.PART, rightId)), bom);
    }

    private PartSide side(long partId, long revisionId) {
        RevisionSide r = mapper.findPartRevision(revisionId);
        if (r == null || r.partId() != partId) {
            throw ApiException.notFound("零件版次");
        }
        LocalDate date = r.released() ? r.effectiveFrom() : BusinessDate.today();
        return new PartSide(r.version(), r.released(), r.effectiveFrom(),
                mapper.findBomRevisionAt(partId, date, !r.released()));
    }

    private void requirePart(long id) {
        if (!mapper.partExists(id)) {
            throw ApiException.notFound("零件");
        }
    }
}
