package com.freeplm.change;

import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.ChangeForm;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.Texts;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormExtension;
import com.freeplm.version.VersionService;
import com.freeplm.version.VersionService.Subject;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 發行類單據的內建欄位，以及隨單據狀態改變的項目版次。發行由 {@link ReleaseAction} 執行。 */
@Component
class ChangeExtension implements FormExtension {

    private static final String DESCRIPTION = "description";
    private static final String PLANNED_DATE = "planned_effective_date";

    private final ChangeMapper mapper;
    private final ReleaseLocks locks;
    private final ReleaseValidator validator;
    private final VersionService versions;
    private final ChangeDiffs diffs;
    private final JsonMapper json;

    ChangeExtension(ChangeMapper mapper, ReleaseLocks locks, ReleaseValidator validator, VersionService versions,
            ChangeDiffs diffs, JsonMapper json) {
        this.mapper = mapper;
        this.locks = locks;
        this.validator = validator;
        this.versions = versions;
        this.diffs = diffs;
        this.json = json;
    }

    @Override
    public boolean supports(String typeCode) {
        return ChangeType.of(typeCode) != null;
    }

    @Override
    public JsonNode values(long formId) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        ChangeForm form = mapper.findForm(formId);
        if (form != null) {
            if (!form.description().isEmpty()) {
                result.put(DESCRIPTION, form.description());
            }
            if (form.plannedEffectiveDate() != null) {
                result.put(PLANNED_DATE, form.plannedEffectiveDate().toString());
            }
        }
        return result;
    }

    @Override
    public void save(long formId, JsonNode values) {
        String date = values.path(PLANNED_DATE).asString(null);
        mapper.saveForm(formId, Texts.orEmpty(values.path(DESCRIPTION).asString(null)), date == null ? null : LocalDate.parse(date));
    }

    /** 先鎖定所有項目，避免檢查後才有人出庫。 */
    @Override
    public List<FieldError> findSubmitProblems(long formId) {
        locks.acquire();
        List<Item> items = mapper.findItems(formId);
        items.forEach(i -> versions.lockSubject(i.kind(), i.subjectId()));
        ChangeForm form = mapper.findForm(formId);
        return validator.check(form.type(), items, ReleaseValidator.effectiveDate(form), true);
    }

    @Override
    public void onTransition(long formId, FormEvent event, Long actorId) {
        switch (event) {
            case SUBMIT -> setInReview(formId, true);
            case RETURN, WITHDRAW -> setInReview(formId, false);
            case REJECT -> close(formId, actorId);
            case CANCEL -> {
                requireNotHeld(mapper.findItems(formId), actorId);
                close(formId, actorId);
            }
            default -> {
                // 核准後的發行由單據設定中的內建動作執行
            }
        }
    }

    private void setInReview(long formId, boolean inReview) {
        mapper.findItems(formId).stream().filter(i -> i.revisionId() != null)
                .forEach(i -> versions.setInReview(i.kind(), i.revisionId(), inReview));
    }

    private void requireNotHeld(List<Item> items, long actorId) {
        List<FieldError> held = items.stream().map(i -> versions.lockSubject(i.kind(), i.subjectId()))
                .filter(s -> s.heldBy() != null && s.holderId() != actorId)
                .map(s -> new FieldError("items", "checked_out", s.heldBy())).toList();
        if (!held.isEmpty()) {
            throw ApiException.conflict("checked_out", held.stream().map(FieldError::message).reduce((a, b) -> a + "；" + b).orElseThrow()
                    + "，請先入庫或取消出庫");
        }
    }

    /** 保存差異後刪除改版的草稿；以「發行」加入的草稿保留，可以加入其他單據。 */
    private void close(long formId, Long actorId) {
        String formNumber = mapper.findForm(formId).formNumber();
        for (Item item : mapper.findItems(formId)) {
            if (item.revisionId() == null) {
                continue;
            }
            mapper.saveDiff(item.id(), json.valueToTree(diffs.compute(item)));
            if (item.action() == Action.REVISE) {
                versions.deleteDraft(item.kind(), item.revisionId(), formNumber, actorId);
            } else {
                versions.setInReview(item.kind(), item.revisionId(), false);
            }
        }
        mapper.deactivateItems(formId);
    }

    /** 他人出庫中的項目不能移除。 */
    static void requireNotHeld(Subject subject, long actorId) {
        if (subject.heldBy() != null && subject.holderId() != actorId) {
            throw ApiException.conflict("checked_out", subject.heldBy() + "，請先入庫或取消出庫");
        }
    }
}
