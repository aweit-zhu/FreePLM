package com.freeplm.ecr;

import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.Texts;
import com.freeplm.ecr.EcrMapper.EcnRef;
import com.freeplm.ecr.EcrMapper.EcrRow;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormExtension;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** ECR 的內建欄位與送簽檢查。必填欄位由單據設定檢查。 */
@Component
class EcrExtension implements FormExtension {

    static final String TYPE = "ECR";

    private final EcrMapper mapper;

    EcrExtension(EcrMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean supports(String typeCode) {
        return TYPE.equals(typeCode);
    }

    @Override
    public JsonNode values(long formId) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        EcrRow e = mapper.find(formId);
        if (e != null) {
            put(result, "reason_type", e.reasonType());
            put(result, "problem", e.problem());
            put(result, "proposal", e.proposal());
            put(result, "urgency", e.urgency());
            put(result, "impact_cost", e.impactCost());
            put(result, "impact_stock", e.impactStock());
            put(result, "impact_schedule", e.impactSchedule());
            put(result, "impact_quality", e.impactQuality());
        }
        return result;
    }

    private static void put(ObjectNode target, String key, String text) {
        if (!text.isEmpty()) {
            target.put(key, text);
        }
    }

    @Override
    public void save(long formId, JsonNode values) {
        mapper.save(formId, new EcrRow(text(values, "reason_type"), text(values, "problem"), text(values, "proposal"),
                text(values, "urgency"), text(values, "impact_cost"), text(values, "impact_stock"),
                text(values, "impact_schedule"), text(values, "impact_quality")));
    }

    private static String text(JsonNode values, String key) {
        return Texts.orEmpty(values.path(key).asString(null));
    }

    @Override
    public List<FieldError> findSubmitProblems(long formId) {
        return mapper.findItems(formId).isEmpty()
                ? List.of(new FieldError("items", "items_required", "請加入至少一個受影響的零件、BOM 或文件")) : List.of();
    }

    @Override
    public void onTransition(long formId, FormEvent event, Long actorId) {
        // 納入與離開 ECN 由 EcrLinks 處理，其他切換沒有專屬資料需要更新
    }

    @Override
    public String blockedReason(long formId, FormEvent event) {
        EcnRef ecn = event == FormEvent.CANCEL ? mapper.findEcn(formId) : null;
        return ecn == null ? null : "這張 ECR 已納入 " + ecn.formNumber() + "，不能取消";
    }
}
