package com.freeplm.part;

import com.freeplm.part.PartMapper.PartScope;
import com.freeplm.part.PartMapper.PartSource;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** 零件版次可編輯的完整內容，也是工作副本與小版本的 JSON 格式。productIds 依編號排序。 */
record PartData(long categoryId, long uomId, PartScope scope, List<Long> productIds, String name, String specification,
        PartSource source, JsonNode attributes) {

    PartData {
        productIds = productIds == null ? List.of() : productIds.stream().sorted().toList();
    }

    /** 分類、單位與歸屬改用 master 的內容。 */
    PartData withMaster(PartData master) {
        return new PartData(master.categoryId, master.uomId, master.scope, master.productIds, name, specification, source,
                attributes);
    }
}
