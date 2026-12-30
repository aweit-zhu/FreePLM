package com.freeplm.webhook;

import com.freeplm.access.Permission;
import com.freeplm.access.PermissionHolders;
import com.freeplm.approval.FormFacts;
import com.freeplm.audit.AuditAction;
import com.freeplm.audit.AuditService;
import com.freeplm.audit.AuditSubject;
import com.freeplm.common.ApiException;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.form.FormCalls;
import com.freeplm.form.FormConfig.ActionEvent;
import com.freeplm.form.FormReader;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.notification.NotificationService;
import com.freeplm.notification.NotificationType;
import com.freeplm.webhook.DeliveryMapper.DeliveryFilter;
import com.freeplm.webhook.DeliveryMapper.DeliveryRow;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 單據事件的外部呼叫紀錄。內容在事件發生時固定，重試與重送都使用相同的識別碼與內容。 */
@Service
class DeliveryService implements FormCalls {

    record DeliveryView(DeliveryRow delivery, JsonNode payload) {
    }

    private final DeliveryMapper mapper;
    private final FormReader forms;
    private final ObjectProvider<FormFacts> facts;
    private final PermissionHolders holders;
    private final NotificationService notifications;
    private final AuditService audit;
    private final JsonMapper json;
    private final Clock clock;

    DeliveryService(DeliveryMapper mapper, FormReader forms, ObjectProvider<FormFacts> facts, PermissionHolders holders,
            NotificationService notifications, AuditService audit, JsonMapper json, Clock clock) {
        this.mapper = mapper;
        this.forms = forms;
        this.facts = facts;
        this.holders = holders;
        this.notifications = notifications;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(long endpointId, long formId, ActionEvent event) {
        FormInfo form = forms.get(formId);
        UUID eventId = UUID.randomUUID();
        ObjectNode payload = json.createObjectNode();
        payload.put("eventId", eventId.toString());
        payload.put("event", event.name());
        payload.put("occurredAt", clock.instant().toString());
        payload.put("formNumber", form.formNumber());
        payload.put("formType", form.typeCode());
        payload.put("title", form.title());
        payload.put("state", form.stateLabel());
        payload.put("team", form.teamLabel());
        payload.set("attributes", json.valueToTree(forms.describe(form)));
        payload.set("items", json.valueToTree(facts.stream().filter(f -> f.supports(form.typeCode())).findFirst()
                .map(f -> f.items(formId)).orElse(List.of())));
        mapper.insert(eventId, formId, endpointId, event, payload);
    }

    @Transactional(readOnly = true)
    public PageResult<DeliveryRow> search(DeliveryFilter filter, PageQuery page) {
        return PageResult.of(mapper.search(filter, page.size(), page.offset()), mapper.count(filter), page);
    }

    @Transactional(readOnly = true)
    public DeliveryView get(long id) {
        return new DeliveryView(require(id), mapper.findPayload(id));
    }

    @Transactional
    public DeliveryView resend(long id, String reason, long actorId) {
        DeliveryRow row = require(id);
        if (mapper.resend(id) == 0) {
            throw ApiException.conflict("delivery_in_progress", "這筆呼叫還在處理中，完成或失敗後才能重送");
        }
        audit.record(actorId, AuditAction.DELIVERY_RESENT, new AuditService.Target(AuditSubject.FORM, row.formId(), row.formNumber()),
                null, Map.of("program", row.endpointName(), "eventId", row.eventId().toString()), reason.strip());
        return get(id);
    }

    /** 達到嘗試上限後標示失敗並通知管理員；單據維持原狀。 */
    @Transactional
    public void fail(DeliveryRow row, Integer responseCode, String error) {
        mapper.fail(row.id(), responseCode, error + "（已嘗試 " + row.attempts() + " 次）");
        notifications.send(holders.find(Permission.SETTING_PROGRAM), NotificationType.DELIVERY_FAILED, "FORM", row.formId(),
                row.formNumber() + " 呼叫「" + row.endpointName() + "」失敗：" + error);
    }

    private DeliveryRow require(long id) {
        DeliveryRow row = mapper.find(id);
        if (row == null) {
            throw ApiException.notFound("呼叫紀錄");
        }
        return row;
    }
}
