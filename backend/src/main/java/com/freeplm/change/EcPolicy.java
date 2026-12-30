package com.freeplm.change;

import com.freeplm.change.ChangeMapper.ProductRef;
import com.freeplm.common.BusinessDate;
import com.freeplm.version.VersionKind;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 判斷項目是否必須走 ECR 與 ECN。加入項目、送簽、發行與出庫時都以當時的產品階段與使用關係判斷。 */
@Component
class EcPolicy {

    private final ChangeMapper mapper;

    EcPolicy(ChangeMapper mapper) {
        this.mapper = mapper;
    }

    /** 相關且處於必須走 EC 階段的產品，沒有時可以使用單項變更單據。 */
    List<ProductRef> products(VersionKind kind, long subjectId) {
        return mapper.findEcProducts(kind, subjectId, BusinessDate.today());
    }

    static String message(String label, List<ProductRef> products) {
        return label + " 與 " + products.stream().map(p -> p.code() + " " + p.name()).collect(Collectors.joining("、"))
                + " 有關，必須走工程變更，請先提出 ECR";
    }
}
