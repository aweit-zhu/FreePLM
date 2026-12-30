package com.freeplm.change;

import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.BomPart;
import com.freeplm.change.ChangeMapper.BomRef;
import com.freeplm.change.ChangeMapper.ChangeForm;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.change.ChangeMapper.ProductRef;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.BusinessDate;
import com.freeplm.version.VersionKind;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Subject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 送簽與發行共用的檢查，一次列出所有問題。 */
@Component
class ReleaseValidator {

    private final ChangeMapper mapper;
    private final VersionService versions;
    private final EcPolicy ec;

    ReleaseValidator(ChangeMapper mapper, VersionService versions, EcPolicy ec) {
        this.mapper = mapper;
        this.versions = versions;
        this.ec = ec;
    }

    /** 計畫生效日與今天較晚者。尚未填寫計畫生效日時以今天計算。 */
    static LocalDate effectiveDate(ChangeForm form) {
        LocalDate today = BusinessDate.today();
        LocalDate planned = form.plannedEffectiveDate();
        return planned == null || planned.isBefore(today) ? today : planned;
    }

    /** @param checkRequired 是否檢查必填的自訂屬性；只在送簽時檢查，簽核期間的設定變更不影響發行 */
    List<FieldError> check(ChangeType type, List<Item> items, LocalDate effectiveDate, boolean checkRequired) {
        List<FieldError> errors = new ArrayList<>();
        if (items.isEmpty()) {
            errors.add(new FieldError("items", "items_required", "至少需要一個項目"));
        }
        for (Item item : items) {
            Subject subject = versions.subject(item.kind(), item.subjectId());
            if (subject.heldBy() != null) {
                add(errors, item, "checked_out", item.kind() == VersionKind.BOM ? "BOM " + subject.heldBy() : subject.heldBy());
            }
            List<ProductRef> products = type == ChangeType.ECN ? List.of() : ec.products(item.kind(), item.subjectId());
            if (!products.isEmpty()) {
                add(errors, item, "ec_required", EcPolicy.message(item.label(), products));
            }
            if (subject.releasedFrom() != null && !effectiveDate.isAfter(subject.releasedFrom())) {
                add(errors, item, "effective_date_conflict", item.label() + " 的 " + subject.releasedRev() + " 版於 "
                        + subject.releasedFrom() + " 生效，本單的生效日（" + effectiveDate + "）必須更晚");
            }
            if (item.kind() == VersionKind.PART && item.action() != Action.RELEASE && item.stockDisposition() == null) {
                add(errors, item, "stock_disposition_required", item.label() + " 尚未指定庫存處置");
            }
            if (item.action() == Action.OBSOLETE) {
                if (item.kind() == VersionKind.PART) {
                    obsoletePart(errors, items, item, effectiveDate);
                }
                continue;
            }
            versions.findSubmitProblems(item.kind(), item.revisionId(), checkRequired)
                    .forEach(p -> add(errors, item, p.code(), p.message()));
            if (item.action() == Action.REVISE && versions.compareWithPrevious(item.kind(), item.revisionId()).same()) {
                add(errors, item, "no_changes", item.label() + " 與 " + subject.releasedRev() + " 版的內容完全相同");
            }
            if (item.kind() == VersionKind.BOM) {
                bomParts(errors, items, item, effectiveDate);
            }
        }
        return errors;
    }

    /** 停用後仍有效的 BOM 不能使用這個零件；同單改版的 BOM 由 {@link #bomParts} 檢查新內容。 */
    private void obsoletePart(List<FieldError> errors, List<Item> items, Item item, LocalDate date) {
        Set<Long> handled = subjects(items, VersionKind.BOM, null);
        for (BomRef bom : mapper.findBomsUsing(item.subjectId(), date)) {
            if (!handled.contains(bom.id())) {
                add(errors, item, "part_in_use", item.label() + " 仍被 " + bom.partNumber() + " 的 BOM 使用，不能停用");
            }
        }
    }

    /** 只檢查 BOM 的子零件在生效日能否使用。 */
    List<FieldError> checkBomParts(List<Item> items, LocalDate effectiveDate) {
        List<FieldError> errors = new ArrayList<>();
        items.stream().filter(i -> i.kind() == VersionKind.BOM && i.action() != Action.OBSOLETE)
                .forEach(i -> bomParts(errors, items, i, effectiveDate));
        return errors;
    }

    private void bomParts(List<FieldError> errors, List<Item> items, Item item, LocalDate date) {
        Set<Long> released = subjects(items, VersionKind.PART, Action.RELEASE);
        Set<Long> obsoleted = subjects(items, VersionKind.PART, Action.OBSOLETE);
        for (BomPart p : mapper.findBomParts(item.revisionId(), date)) {
            if (obsoleted.contains(p.id())) {
                add(errors, item, "part_obsolete", item.label() + " 使用的 " + p.partNumber() + " 將由本單停用");
            } else if (p.obsoleteFrom() != null) {
                add(errors, item, "part_obsolete", item.label() + " 使用的 " + p.partNumber()
                        + (p.obsoleteFrom().isAfter(BusinessDate.today()) ? " 將於 " + p.obsoleteFrom() + " 停用" : " 已停用"));
            } else if (!p.effective() && !released.contains(p.id())) {
                add(errors, item, "part_not_released", item.label() + " 使用的 " + p.partNumber() + " 在 " + date
                        + " 沒有生效的版次，請先發行該零件");
            }
        }
    }

    /** action 為 null 時不限處理方式。 */
    private static Set<Long> subjects(List<Item> items, VersionKind kind, Action action) {
        Set<Long> ids = new HashSet<>();
        items.stream().filter(i -> i.kind() == kind && (action == null || i.action() == action)).forEach(i -> ids.add(i.subjectId()));
        return ids;
    }

    private static void add(List<FieldError> errors, Item item, String code, String message) {
        errors.add(new FieldError("items." + item.id(), code, message));
    }
}
