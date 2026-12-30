package com.freeplm.form;

import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.form.FormActionHandler.FormContext;
import com.freeplm.form.FormConfig.Action;
import com.freeplm.form.FormConfig.ActionEvent;
import com.freeplm.form.FormConfig.State;
import com.freeplm.form.FormConfig.Transition;
import com.freeplm.form.FormMapper.AttachmentRow;
import com.freeplm.form.FormMapper.FormRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 單據的狀態切換。內建動作與狀態變更在同一交易，任一動作失敗時全部回復。
 * 誰可以執行由呼叫者檢查。
 */
@Service
public class FormLifecycle {

    private final FormMapper mapper;
    private final FormTypeService types;
    private final FormAttributes attributes;
    private final FormContents contents;
    private final FormActions actions;
    private final FormCalls calls;
    private final AuditService audit;

    FormLifecycle(FormMapper mapper, FormTypeService types, FormAttributes attributes, FormContents contents,
            FormActions actions, FormCalls calls, AuditService audit) {
        this.mapper = mapper;
        this.types = types;
        this.attributes = attributes;
        this.contents = contents;
        this.actions = actions;
        this.calls = calls;
        this.audit = audit;
    }

    /**
     * 執行設定中的切換；設定沒有這個切換時拒絕。
     *
     * @param toState 目標狀態，只有手動與系統切換需要指定，其他為 null
     * @param actorId 為空代表由系統觸發
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void fire(long formId, FormEvent event, String toState, Long actorId, String reason) {
        if (mapper.lock(formId) == null) {
            throw ApiException.notFound("單據");
        }
        FormRow form = mapper.findForm(formId);
        FormConfig config = types.config(form.typeVersionId());
        Transition transition = config.transitions().stream()
                .filter(t -> t.from().equals(form.stateCode()) && t.event() == event && (toState == null || t.to().equals(toState)))
                .findFirst().orElseThrow(() -> ApiException.conflict("invalid_transition",
                        contents.extensions(form.typeCode()).stream().map(e -> e.blockedReason(formId, event))
                                .filter(Objects::nonNull).findFirst().orElse("「" + form.stateLabel() + "」的單據不能執行「" + event.label() + "」")));
        if (event == FormEvent.SUBMIT) {
            requireComplete(form, config);
        }
        State target = config.state(transition.to());
        contents.extensions(form.typeCode()).forEach(e -> {
            e.onTransition(formId, event, actorId);
            if (target.category().closed()) {
                e.onClosed(formId, target.category(), actorId);
            }
        });
        List<ActionEvent> events = actionsOf(event, target);
        events.forEach(e -> {
            for (Action a : config.actions()) {
                if (a.event() == e && a.handler() != null) {
                    actions.run(a.handler(), new FormContext(formId, form.typeCode(), form.ownerId(), actorId, a.settings()));
                }
            }
        });
        mapper.updateState(formId, target.code(), target.category().closed(), event == FormEvent.CANCEL ? reason : null, actorId);
        audit.record(actorId, AuditAction.STATE_CHANGED, target(form), Map.of("state", form.stateLabel()),
                Map.of("state", target.label()), reason);
        // 在狀態更新後排入，送出的內容為完成後的單據
        events.forEach(e -> config.actions().stream().filter(a -> a.event() == e && a.endpointId() != null)
                .forEach(a -> calls.enqueue(a.endpointId(), formId, e)));
    }

    private static List<ActionEvent> actionsOf(FormEvent event, State target) {
        List<ActionEvent> result = new ArrayList<>();
        switch (event) {
            case SUBMIT -> result.add(ActionEvent.SUBMIT);
            case APPROVE -> result.add(ActionEvent.APPROVE);
            case RETURN -> result.add(ActionEvent.RETURN);
            case REJECT -> result.add(ActionEvent.REJECT);
            default -> {
                // 其他事件只在結案時有動作
            }
        }
        if (target.category() == StateCategory.COMPLETED) {
            result.add(ActionEvent.CLOSE);
        }
        return result;
    }

    private void requireComplete(FormRow form, FormConfig config) {
        List<FieldError> problems = new ArrayList<>(attributes.missingAtSubmit(config, contents.read(form),
                mapper.findAttachments(form.id()).stream().map(AttachmentRow::fieldKey).filter(Objects::nonNull)
                        .collect(Collectors.toSet())));
        contents.extensions(form.typeCode()).forEach(e -> problems.addAll(e.findSubmitProblems(form.id())));
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "incomplete", "還有內容尚未填寫或不符合送簽條件", problems);
        }
    }

    static AuditService.Target target(FormRow form) {
        return new AuditService.Target(AuditSubject.FORM, form.id(), form.formNumber());
    }
}
