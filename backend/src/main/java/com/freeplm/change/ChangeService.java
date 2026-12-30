package com.freeplm.change;

import com.freeplm.access.CurrentUser;
import com.freeplm.access.Permission;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.bom.BomService;
import com.freeplm.change.ChangeDiffs.Diff;
import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.ChangeForm;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.change.ChangeMapper.ProductRef;
import com.freeplm.change.ChangeMapper.StockDisposition;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.form.FormDrafts;
import com.freeplm.form.StateCategory;
import com.freeplm.lifecycle.EditScopePolicy;
import com.freeplm.lifecycle.TeamSubject;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Subject;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 發行類單據的受影響項目，以及已發行項目的出庫。 */
@Service
class ChangeService {

    /** diff 為與前一版的差異，停用的項目為 null。version 與 status 在草稿刪除後為 null。 */
    record ItemView(long id, VersionKind kind, long subjectId, String number, String name, Action action, Long revisionId,
            String status, String heldBy, StockDisposition stockDisposition, Diff diff) {
    }

    /**
     * kinds 為可以加入的項目種類，canEdit 為可以增減項目。effectiveDate 發行後為生效日，發行前為現在完成簽核時的生效日，否決或取消後為 null。
     */
    record ChangeView(List<VersionKind> kinds, boolean canEdit, boolean released, LocalDate effectiveDate, List<ItemView> items) {
    }

    /** problem 為不能加入單據的原因。 */
    record AddOptions(List<Action> actions, String problem) {
    }

    enum CheckoutMode {
        /** 草稿，可以直接出庫。 */
        DRAFT,
        /** 已發行，出庫時建立變更單據。 */
        CHANGE,
        /** 必須先提出 ECR。 */
        ECR,
        DENIED
    }

    /** formId 與 formNumber 為目前占用這筆資料的單據。products 為必須走 EC 的相關產品。 */
    record CheckoutOptions(CheckoutMode mode, String message, Long formId, String formNumber, String typeCode,
            List<ProductRef> products, Long ecrTypeId) {
    }

    private final ChangeMapper mapper;
    private final ChangeDiffs diffs;
    private final EcPolicy ec;
    private final VersionService versions;
    private final BomService boms;
    private final FormDrafts forms;
    private final EditScopePolicy policy;
    private final AuditService audit;

    ChangeService(ChangeMapper mapper, ChangeDiffs diffs, EcPolicy ec, VersionService versions, BomService boms, FormDrafts forms,
            EditScopePolicy policy, AuditService audit) {
        this.mapper = mapper;
        this.diffs = diffs;
        this.ec = ec;
        this.versions = versions;
        this.boms = boms;
        this.forms = forms;
        this.policy = policy;
        this.audit = audit;
    }

    // ---- 查詢 ----

    @Transactional(readOnly = true)
    public ChangeView view(long formId, CurrentUser me) {
        ChangeForm form = require(formId);
        boolean released = form.effectiveDate() != null;
        return new ChangeView(form.type().kinds, form.category() == StateCategory.DRAFT && form.ownerId() == me.id(), released,
                released ? form.effectiveDate() : form.category().closed() ? null : ReleaseValidator.effectiveDate(form),
                mapper.findItems(formId).stream().map(i -> view(i)).toList());
    }

    private ItemView view(Item i) {
        Subject s = versions.subject(i.kind(), i.subjectId());
        boolean working = i.revisionId() != null && s.latest().revisionId() == i.revisionId();
        return new ItemView(i.id(), i.kind(), i.subjectId(), i.number(), i.name(), i.action(), i.revisionId(),
                working ? s.latest().status() : null, i.active() && working ? s.heldBy() : null, i.stockDisposition(), diffs.find(i));
    }

    /** 選擇項目後，可以使用的處理方式。partId 只用於 BOM：零件還沒有 BOM 時，加入後會建立 A.1。 */
    @Transactional(readOnly = true)
    public AddOptions options(long formId, VersionKind kind, Long id, Long partId, CurrentUser me) {
        ChangeType type = require(formId).type();
        Long subjectId = subjectId(kind, id, partId);
        if (subjectId == null) {
            List<ProductRef> products = type == ChangeType.ECN ? List.of() : ec.products(VersionKind.PART, partId);
            return new AddOptions(List.of(Action.RELEASE), products.isEmpty() ? null : EcPolicy.message("這個零件", products));
        }
        Subject s = requireSubject(kind, subjectId);
        List<Action> actions = s.released() ? List.of(Action.REVISE, Action.OBSOLETE) : List.of(Action.RELEASE);
        ApiException problem = problem(type, s, subjectId, actions.get(0), me);
        return new AddOptions(actions, problem == null ? null : problem.getMessage());
    }

    // ---- 項目 ----

    @Transactional
    public ChangeView addItem(long formId, VersionKind kind, Long id, Long partId, Action action, CurrentUser me) {
        ChangeForm form = requireEditable(formId, me);
        if (!form.type().kinds.contains(kind)) {
            throw ApiException.conflict("wrong_kind", "這張單據只能處理" + form.type().kinds.get(0).label() + "，" + kind.label() + "請使用 "
                    + kind.changeForm());
        }
        Long existing = subjectId(kind, id, partId);
        long subjectId = existing != null ? existing : boms.ensure(partId, me);
        record(form, me, () -> add(form, versions.lockSubject(kind, subjectId), kind, subjectId, action, me));
        return view(formId, me);
    }

    /** 回傳本單處理的版次，停用時為 null。 */
    private Long add(ChangeForm form, Subject subject, VersionKind kind, long subjectId, Action action, CurrentUser me) {
        if (subject == null) {
            throw ApiException.invalid("id", "item_not_found", "選擇的" + kind.label() + "不存在");
        }
        ApiException problem = problem(form.type(), subject, subjectId, action, me);
        if (problem != null) {
            throw problem;
        }
        Long revisionId = switch (action) {
            case RELEASE -> subject.latest().revisionId();
            case REVISE -> versions.revise(kind, subjectId, form.formNumber(), me.id());
            case OBSOLETE -> null;
        };
        mapper.insertItem(form.id(), kind, subjectId, action, revisionId);
        return revisionId;
    }

    /**
     * 不能以指定方式加入單據的原因，可以加入時為 null。ECN 可以同時處理三種資料，因此以建立 ECN 的權限代替各資料的編輯權限；
     * 修改內容時仍須有該資料的編輯權限。
     */
    private ApiException problem(ChangeType type, Subject s, long subjectId, Action action, CurrentUser me) {
        String label = label(s);
        if (s.formId() != null) {
            return ApiException.conflict("item_occupied", label + " 已在單據 " + s.formNumber() + " 處理中");
        }
        if (s.obsoleteFrom() != null) {
            return ApiException.conflict("item_obsolete", label + " 已停用或已排定於 " + s.obsoleteFrom() + " 停用");
        }
        if (action == Action.RELEASE && s.released()) {
            return ApiException.conflict("already_released", label + " 已經發行過，請使用改版或停用");
        }
        if (action != Action.RELEASE && !s.released()) {
            return ApiException.conflict("not_released", label + " 尚未發行，請使用發行");
        }
        String denied = policy.denied(me,
                type == ChangeType.ECN ? Permission.CHANGE_DOCUMENT_CREATE : versions.permission(s.kind()), s.latest().productIds());
        if (denied != null) {
            return ApiException.forbidden("not_editable", denied);
        }
        List<ProductRef> products = type == ChangeType.ECN ? List.of() : ec.products(s.kind(), subjectId);
        return products.isEmpty() ? null : new ApiException(HttpStatus.CONFLICT, "ec_required", EcPolicy.message(label, products),
                products.stream().map(p -> new FieldError(null, "ec_required", p.code() + " " + p.name())).toList());
    }

    @Transactional
    public ChangeView removeItem(long formId, long itemId, CurrentUser me) {
        ChangeForm form = requireEditable(formId, me);
        Item item = requireItem(formId, itemId);
        ChangeExtension.requireNotHeld(versions.lockSubject(item.kind(), item.subjectId()), me.id());
        record(form, me, () -> {
            mapper.deleteItem(itemId);
            if (item.action() == Action.REVISE) {
                versions.deleteDraft(item.kind(), item.revisionId(), form.formNumber(), me.id());
            }
            return null;
        });
        return view(formId, me);
    }

    @Transactional
    public ChangeView updateStock(long formId, long itemId, StockDisposition stock, CurrentUser me) {
        ChangeForm form = requireEditable(formId, me);
        Item item = requireItem(formId, itemId);
        if (item.kind() != VersionKind.PART || item.action() == Action.RELEASE) {
            throw ApiException.conflict("stock_not_applicable", "只有改版與停用的零件需要指定庫存處置");
        }
        record(form, me, () -> {
            mapper.updateStock(itemId, stock);
            return null;
        });
        return view(formId, me);
    }

    private void record(ChangeForm form, CurrentUser me, java.util.function.Supplier<?> change) {
        List<String> before = describeItems(form.id());
        change.get();
        audit.recordUpdate(me.id(), target(form), Map.of("changeItems", before), Map.of("changeItems", describeItems(form.id())));
    }

    // ---- 出庫 ----

    @Transactional(readOnly = true)
    public CheckoutOptions checkoutOptions(VersionKind kind, long id, CurrentUser me) {
        Subject s = requireSubject(kind, id);
        ChangeType changeType = ChangeType.of(kind);
        String type = changeType.name();
        if (!s.latest().status().equals("RELEASED")) {
            return new CheckoutOptions(CheckoutMode.DRAFT, null, s.formId(), s.formNumber(), type, List.of(), null);
        }
        ApiException problem = problem(changeType, s, id, Action.REVISE, me);
        if (problem != null && problem.code().equals("ec_required")) {
            return new CheckoutOptions(CheckoutMode.ECR, problem.getMessage(), null, null, type, ec.products(kind, id),
                    forms.creatable("ECR", me));
        }
        String denied = problem != null ? problem.getMessage() : forms.denied(type, me);
        return new CheckoutOptions(denied == null ? CheckoutMode.CHANGE : CheckoutMode.DENIED, denied, s.formId(), s.formNumber(),
                type, List.of(), null);
    }

    /** 建立變更單據與下一個草稿版次，並出庫給操作者。任何一步失敗時全部回復。回傳單據的 id。 */
    @Transactional
    public long checkout(VersionKind kind, long id, String title, TeamSubject team, Map<String, String> attributes, CurrentUser me) {
        Subject subject = versions.lockSubject(kind, id);
        if (subject == null) {
            throw ApiException.notFound(kind.label());
        }
        if (!subject.latest().status().equals("RELEASED")) {
            throw ApiException.conflict("not_released", subject.formNumber() == null ? label(subject) + " 是草稿，可以直接出庫"
                    : label(subject) + " 已在單據 " + subject.formNumber() + " 處理中");
        }
        ApiException problem = problem(ChangeType.of(kind), subject, id, Action.REVISE, me);
        if (problem != null) {
            throw problem;
        }
        long formId = forms.create(ChangeType.of(kind).name(), title, team, attributes, me);
        ChangeForm form = require(formId);
        record(form, me, () -> {
            versions.checkout(kind, add(form, subject, kind, id, Action.REVISE, me), me);
            return null;
        });
        return formId;
    }

    // ---- 共用 ----

    private Long subjectId(VersionKind kind, Long id, Long partId) {
        if (id != null) {
            return id;
        }
        if (kind != VersionKind.BOM || partId == null) {
            throw ApiException.invalid("id", "item_required", "請選擇" + kind.label());
        }
        return mapper.findBomOf(partId);
    }

    private Subject requireSubject(VersionKind kind, long id) {
        Subject s = versions.subject(kind, id);
        if (s == null) {
            throw ApiException.notFound(kind.label());
        }
        return s;
    }

    private ChangeForm require(long formId) {
        ChangeForm form = mapper.findForm(formId);
        if (form == null) {
            throw ApiException.notFound("變更單據");
        }
        return form;
    }

    private ChangeForm requireEditable(long formId, CurrentUser me) {
        mapper.lockForm(formId);
        ChangeForm form = require(formId);
        if (form.ownerId() != me.id()) {
            throw ApiException.forbidden("not_owner", "只有申請人 " + form.ownerName() + " 可以增減項目");
        }
        if (form.category() != StateCategory.DRAFT) {
            throw ApiException.conflict("not_editable", "「" + form.stateLabel() + "」的單據不能修改");
        }
        return form;
    }

    private Item requireItem(long formId, long itemId) {
        return mapper.findItems(formId).stream().filter(i -> i.id() == itemId).findFirst()
                .orElseThrow(() -> ApiException.notFound("項目"));
    }

    private static String label(Subject s) {
        return s.kind() == VersionKind.BOM ? s.number() + " 的 BOM" : s.number();
    }

    private List<String> describeItems(long formId) {
        return mapper.findItems(formId).stream().map(ChangeService::describe).toList();
    }

    static String describe(Item i) {
        return i.label() + "（" + i.action().label + (i.stockDisposition() == null ? "" : "，庫存" + i.stockDisposition().label) + "）";
    }

    static AuditService.Target target(ChangeForm form) {
        return new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber());
    }
}
