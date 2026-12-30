package com.freeplm.impact;

import com.freeplm.common.BusinessDate;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/** 由單據的受影響項目反查上層零件與受影響產品。依目前的 BOM 即時計算，不另外儲存。 */
@Service
public class ImpactService {

    /**
     * 使用受影響項目的上層零件。via 為直接使用的子零件或文件，products 為以它為成品的產品代碼，沒有時為 null。
     * draftOnly 代表只有尚未發行的 BOM 使用。
     */
    public record Upper(long partId, String partNumber, String name, String via, String products, boolean draftOnly) {
    }

    public record ProductRef(long id, String code, String name) {
    }

    public record Impact(List<Upper> uppers, List<ProductRef> products) {
    }

    private final ImpactMapper mapper;

    ImpactService(ImpactMapper mapper) {
        this.mapper = mapper;
    }

    public Impact find(long formId) {
        LocalDate today = BusinessDate.today();
        return new Impact(mapper.findUppers(formId, today), mapper.findProducts(formId, today));
    }
}
