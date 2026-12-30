package com.freeplm.ecn;

import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.ecn.EcnMapper.EcrRef;
import com.freeplm.ecn.EcnMapper.Task;
import com.freeplm.ecr.EcrLinks;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormExtension;
import com.freeplm.form.StateCategory;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** ECN 的來源檢查，以及結束時的 ECR 狀態。內建欄位與受影響項目由發行類單據共用的擴充處理。 */
@Component
class EcnExtension implements FormExtension {

    static final String TYPE = "ECN";

    private final EcnMapper mapper;
    private final ObjectProvider<EcrLinks> links;
    private final ObjectProvider<EcnService> service;

    EcnExtension(EcnMapper mapper, ObjectProvider<EcrLinks> links, ObjectProvider<EcnService> service) {
        this.mapper = mapper;
        this.links = links;
        this.service = service;
    }

    @Override
    public boolean supports(String typeCode) {
        return TYPE.equals(typeCode);
    }

    @Override
    public JsonNode values(long formId) {
        return JsonNodeFactory.instance.objectNode();
    }

    @Override
    public void save(long formId, JsonNode values) {
        // 內建欄位由發行類單據共用的擴充儲存
    }

    @Override
    public List<FieldError> findSubmitProblems(long formId) {
        return mapper.findEcrs(formId).isEmpty()
                ? List.of(new FieldError("source_ecrs", "ecr_required", "請納入至少一張已核准的 ECR")) : List.of();
    }

    @Override
    public void onTransition(long formId, FormEvent event, Long actorId) {
        if (event == FormEvent.APPROVE) {
            service.getObject().notifyAssignees(formId);
        }
    }

    /** 否決或取消時釋出 ECR；結案時執行項目須全部完成，並一併結案 ECR。 */
    @Override
    public void onClosed(long formId, StateCategory category, Long actorId) {
        List<EcrRef> ecrs = mapper.findEcrs(formId);
        if (category == StateCategory.TERMINATED) {
            ecrs.forEach(e -> links.getObject().release(e.id(), actorId));
            return;
        }
        List<Task> open = mapper.findTasks(formId).stream().filter(t -> t.completedAt() == null).toList();
        if (!open.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "open_tasks", "還有執行項目尚未完成，不能結案", open.stream()
                    .map(t -> new FieldError(null, "open_task", t.description() + "（" + t.assigneeName() + "，期限 " + t.dueDate() + "）"))
                    .toList());
        }
        ecrs.forEach(e -> links.getObject().close(e.id(), actorId));
    }
}
