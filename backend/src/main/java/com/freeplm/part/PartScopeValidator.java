package com.freeplm.part;

import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.part.PartStructureMapper.ScopeRow;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * BOM 的歸屬規則：共用零件的 BOM 只能使用共用零件；專用零件的 BOM 可使用共用零件，
 * 或適用產品涵蓋上層所有適用產品的專用零件。寫入前的檢查須先取得 BOM_STRUCTURE 鎖。
 */
@Service
public class PartScopeValidator {

    /** productIds 為空集合代表共用。 */
    public record PartScopeRef(long id, String partNumber, Set<Long> productIds, List<String> productCodes) {
    }

    private final PartStructureMapper mapper;

    PartScopeValidator(PartStructureMapper mapper) {
        this.mapper = mapper;
    }

    public Map<Long, PartScopeRef> find(Collection<Long> partIds) {
        return partIds.isEmpty() ? Map.of() : group(mapper.findScopes(partIds));
    }

    /** 不能使用時回傳原因，可以使用時為 null。 */
    public String problem(PartScopeRef parent, PartScopeRef child) {
        if (allows(parent.productIds(), child.productIds())) {
            return null;
        }
        return child.partNumber() + " 是 " + String.join("、", child.productCodes()) + " 專用零件，不能用在"
                + (parent.productIds().isEmpty() ? "共用零件的 BOM" : " " + String.join("、", parent.productCodes()) + " 的 BOM")
                + "。需要使用時，請由有權限者調整零件歸屬";
    }

    /** 變更歸屬後，使用它的上層與它使用的子零件都必須仍符合規則。 */
    void requireScopeChange(long partId, Set<Long> productIds) {
        List<String> parents = group(mapper.findParentScopes(partId, BusinessDate.today())).values().stream()
                .filter(p -> !allows(p.productIds(), productIds)).map(PartScopeRef::partNumber).toList();
        List<String> children = group(mapper.findChildScopes(partId, BusinessDate.today())).values().stream()
                .filter(c -> !allows(productIds, c.productIds())).map(PartScopeRef::partNumber).toList();
        if (!parents.isEmpty()) {
            throw rejected("scope_breaks_parent", "以下 BOM 正在使用這個零件，變更後會不符合歸屬規則：", parents);
        }
        if (!children.isEmpty()) {
            throw rejected("scope_breaks_child", "這個零件的 BOM 使用以下專用零件，變更後會不符合歸屬規則：", children);
        }
    }

    private static ApiException rejected(String code, String message, List<String> numbers) {
        return new ApiException(HttpStatus.CONFLICT, code, message + String.join("、", numbers),
                numbers.stream().map(n -> new FieldError("scope", code, n)).toList());
    }

    private static boolean allows(Set<Long> parent, Set<Long> child) {
        return child.isEmpty() || (!parent.isEmpty() && child.containsAll(parent));
    }

    private static Map<Long, PartScopeRef> group(List<ScopeRow> rows) {
        return rows.stream().collect(Collectors.groupingBy(ScopeRow::id, LinkedHashMap::new,
                Collectors.collectingAndThen(Collectors.toList(), g -> new PartScopeRef(g.get(0).id(),
                        g.get(0).partNumber(),
                        g.stream().map(ScopeRow::productId).filter(Objects::nonNull).collect(Collectors.toSet()),
                        g.stream().map(ScopeRow::productCode).filter(Objects::nonNull).toList()))));
    }
}
