package com.freeplm.approval;

import com.freeplm.approval.Flow.Condition;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.FlowMapper.FlowRow;
import com.freeplm.approval.FlowMapper.FlowStatus;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.ApiException;
import com.freeplm.form.FormApprovals;
import com.freeplm.form.FormConfig;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 單據架構需要由簽核模組確認的事項。 */
@Component
class ApprovalGuard implements FormApprovals {

    private final FlowMapper flows;
    private final FlowRules rules;
    private final ApprovalMapper approvals;
    private final ObjectProvider<FinalConfirmation> confirmations;
    private final JsonMapper json;

    ApprovalGuard(FlowMapper flows, FlowRules rules, ApprovalMapper approvals, ObjectProvider<FinalConfirmation> confirmations,
            JsonMapper json) {
        this.flows = flows;
        this.rules = rules;
        this.approvals = approvals;
        this.confirmations = confirmations;
        this.json = json;
    }

    @Override
    public List<FieldError> checkPublish(long typeId, String typeCode, FormConfig config) {
        FlowRow flow = flows.find(typeId, FlowStatus.ACTIVE);
        if (flow == null) {
            return List.of(new FieldError("approvalFlow", "flow_required", "尚未發布簽核流程，請先到「簽核流程」設定"));
        }
        // 只需要條件，簽核人與程式在發布流程與送簽時檢查
        List<Step> steps = flows.findSteps(flow.id()).stream().map(s -> new Step(s.stepKey(), s.name(), s.kind(), s.mode(), null,
                s.handlerCode(), s.endpointId(), s.waitMode(), s.dueDays(),
                s.condition() == null ? null : json.treeToValue(s.condition(), Condition.class))).toList();
        return rules.checkConditions(steps, typeCode, config).stream()
                .map(e -> new FieldError("approvalFlow", e.code(), "簽核流程" + e.message())).toList();
    }

    @Override
    public void checkTransfer(long formId, long newOwnerId) {
        if (approvals.hasOpenTask(formId, newOwnerId)) {
            throw ApiException.conflict("has_approval_task", "這位人員在這張單據還有待簽任務，請先改派該任務");
        }
        if (confirmations.stream().anyMatch(c -> c.hasPending(formId, newOwnerId))) {
            throw ApiException.conflict("has_confirmation", "這位人員在這張單據還有待確認的 BOM，請先改派");
        }
    }
}
