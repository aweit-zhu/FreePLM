package com.freeplm.ecr;

import com.freeplm.access.CurrentUser;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.Texts;
import com.freeplm.ecr.EcrMapper.EcnRef;
import com.freeplm.ecr.EcrMapper.Item;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.form.StateCategory;
import com.freeplm.impact.ImpactService;
import com.freeplm.impact.ImpactService.Impact;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ECR 的受影響項目與影響範圍。項目只供評估，不需要編輯權限，也不會占用項目。 */
@Service
class EcrService {

    /** ecn 為目前歸屬的 ECN，沒有時為 null。 */
    record EcrView(boolean canEdit, EcnRef ecn, List<Item> items, Impact impact) {
    }

    private final EcrMapper mapper;
    private final FormReader forms;
    private final VersionService versions;
    private final ImpactService impact;
    private final AuditService audit;

    EcrService(EcrMapper mapper, FormReader forms, VersionService versions, ImpactService impact, AuditService audit) {
        this.mapper = mapper;
        this.forms = forms;
        this.versions = versions;
        this.impact = impact;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public EcrView view(long formId, CurrentUser me) {
        FormInfo form = requireEcr(forms.get(formId));
        return new EcrView(form.category() == StateCategory.DRAFT && form.ownerId() == me.id(), mapper.findEcn(formId),
                mapper.findItems(formId), impact.find(formId));
    }

    @Transactional
    public EcrView addItem(long formId, VersionKind kind, long id, String note, CurrentUser me) {
        FormInfo form = requireEditable(formId, me);
        if (versions.subject(kind, id) == null) {
            throw ApiException.invalid("id", "item_not_found", "選擇的" + kind.label() + "不存在");
        }
        mapper.findItems(formId).stream().filter(i -> i.kind() == kind && i.subjectId() == id).findFirst().ifPresent(i -> {
            throw ApiException.conflict("item_exists", i.label() + " 已在這張 ECR 中");
        });
        return record(form, me, () -> mapper.insertItem(formId, kind, id, Texts.orEmpty(note)));
    }

    @Transactional
    public EcrView updateNote(long formId, long itemId, String note, CurrentUser me) {
        FormInfo form = requireEditable(formId, me);
        requireItem(formId, itemId);
        return record(form, me, () -> mapper.updateNote(itemId, Texts.orEmpty(note)));
    }

    @Transactional
    public EcrView removeItem(long formId, long itemId, CurrentUser me) {
        FormInfo form = requireEditable(formId, me);
        requireItem(formId, itemId);
        return record(form, me, () -> mapper.deleteItem(itemId));
    }

    private EcrView record(FormInfo form, CurrentUser me, Runnable change) {
        List<String> before = describeItems(form.id());
        change.run();
        audit.recordUpdate(me.id(), new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber()),
                Map.of("affectedItems", before), Map.of("affectedItems", describeItems(form.id())));
        return view(form.id(), me);
    }

    private List<String> describeItems(long formId) {
        return mapper.findItems(formId).stream().map(i -> i.label() + (i.note().isEmpty() ? "" : "（" + i.note() + "）")).toList();
    }

    private void requireItem(long formId, long itemId) {
        if (mapper.findItems(formId).stream().noneMatch(i -> i.id() == itemId)) {
            throw ApiException.notFound("項目");
        }
    }

    private FormInfo requireEditable(long formId, CurrentUser me) {
        FormInfo form = requireEcr(forms.lock(formId));
        if (form.ownerId() != me.id()) {
            throw ApiException.forbidden("not_owner", "只有申請人 " + form.ownerName() + " 可以增減項目");
        }
        if (form.category() != StateCategory.DRAFT) {
            throw ApiException.conflict("not_editable", "「" + form.stateLabel() + "」的單據不能修改"
                    + (form.category() == StateCategory.IN_REVIEW ? "，可以先撤回" : ""));
        }
        return form;
    }

    private static FormInfo requireEcr(FormInfo form) {
        if (!form.typeCode().equals(EcrExtension.TYPE)) {
            throw ApiException.notFound("ECR");
        }
        return form;
    }
}
