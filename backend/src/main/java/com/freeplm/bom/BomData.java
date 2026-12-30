package com.freeplm.bom;

import com.freeplm.common.Texts;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** BOM 版次可編輯的完整內容，也是工作副本與小版本的 JSON 格式。lines 依項次排序。 */
record BomData(String description, int baseQuantity, JsonNode attributes, List<Line> lines) {

    /** substitutes 依優先順序排列。 */
    record Line(int lineNo, long partId, BigDecimal quantity, String referenceDesignator, JsonNode attributes,
            String remark, List<Substitute> substitutes) {

        Line {
            quantity = plain(quantity);
            referenceDesignator = Texts.orEmpty(referenceDesignator);
            remark = Texts.orEmpty(remark);
            substitutes = substitutes == null ? List.of() : List.copyOf(substitutes);
        }
    }

    record Substitute(long partId, BigDecimal quantity) {

        Substitute {
            quantity = plain(quantity);
        }
    }

    BomData {
        description = Texts.orEmpty(description);
        lines = lines == null ? List.of() : lines.stream().sorted(Comparator.comparingInt(Line::lineNo)).toList();
    }

    /** 主料與替代料。 */
    Set<Long> componentIds() {
        Set<Long> ids = new LinkedHashSet<>();
        lines.forEach(l -> {
            ids.add(l.partId());
            l.substitutes().forEach(s -> ids.add(s.partId()));
        });
        return ids;
    }

    /** 去除尾端的 0，並避免以科學記號表示整數。 */
    private static BigDecimal plain(BigDecimal n) {
        BigDecimal stripped = n.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
