package com.freeplm.ecr;

import com.freeplm.common.ApiException;
import com.freeplm.ecr.EcrMapper.EcnRef;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormLifecycle;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.StateCategory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** ECR 與 ECN 的歸屬，以及隨之改變的 ECR 狀態。由 ECN 在同一交易內呼叫，權限由呼叫者檢查。 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class EcrLinks {

    private final EcrMapper mapper;
    private final FormReader forms;
    private final FormLifecycle lifecycle;

    EcrLinks(EcrMapper mapper, FormReader forms, FormLifecycle lifecycle) {
        this.mapper = mapper;
        this.forms = forms;
        this.lifecycle = lifecycle;
    }

    /** 納入 ECN，狀態變為「執行中」。鎖定後才檢查，因此一張 ECR 不會同時納入兩張 ECN。 */
    public void include(long ecrId, long ecnId, Long actorId) {
        FormInfo ecr = lock(ecrId);
        EcnRef current = mapper.findEcn(ecrId);
        if (current != null) {
            throw ApiException.conflict("ecr_included", ecr.formNumber() + " 已納入 " + current.formNumber());
        }
        if (ecr.category() != StateCategory.APPROVED) {
            throw ApiException.conflict("ecr_not_approved",
                    ecr.formNumber() + " 目前為「" + ecr.stateLabel() + "」，只有已核准的 ECR 可以納入 ECN");
        }
        mapper.updateEcn(ecrId, ecnId);
        lifecycle.fire(ecrId, FormEvent.SYSTEM, "IN_PROGRESS", actorId, null);
    }

    /** 從 ECN 移除，或 ECN 被否決、取消時，回到「已核准」並可納入其他 ECN。 */
    public void release(long ecrId, Long actorId) {
        lock(ecrId);
        lifecycle.fire(ecrId, FormEvent.SYSTEM, "APPROVED", actorId, null);
        mapper.updateEcn(ecrId, null);
    }

    /** ECN 結案後一併結案，保留歸屬。 */
    public void close(long ecrId, Long actorId) {
        lock(ecrId);
        lifecycle.fire(ecrId, FormEvent.SYSTEM, "CLOSED", actorId, null);
    }

    private FormInfo lock(long ecrId) {
        FormInfo form = forms.lock(ecrId);
        if (!form.typeCode().equals(EcrExtension.TYPE)) {
            throw ApiException.notFound("ECR");
        }
        return form;
    }
}
