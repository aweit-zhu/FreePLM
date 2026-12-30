package com.freeplm.phase;

import com.freeplm.common.ApiException;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.Texts;
import com.freeplm.form.FormEvent;
import com.freeplm.form.FormExtension;
import com.freeplm.form.FormReader;
import com.freeplm.lifecycle.TeamService;
import com.freeplm.phase.PhaseMapper.ReviewRow;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** 階段審查單的內建欄位與送簽檢查。核准後由 {@link AdvancePhaseAction} 推進階段。 */
@Component
class PhaseReviewExtension implements FormExtension {

    static final String TYPE = "PR";
    private static final String NOTE = "note";

    private final PhaseMapper mapper;
    private final PhaseGates gates;
    private final TeamService teams;
    private final ObjectProvider<FormReader> forms;
    private final JsonMapper json;

    PhaseReviewExtension(PhaseMapper mapper, PhaseGates gates, TeamService teams,
            ObjectProvider<FormReader> forms, JsonMapper json) {
        this.mapper = mapper;
        this.gates = gates;
        this.teams = teams;
        this.forms = forms;
        this.json = json;
    }

    @Override
    public boolean supports(String typeCode) {
        return TYPE.equals(typeCode);
    }

    @Override
    public JsonNode values(long formId) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        ReviewRow review = mapper.find(formId);
        if (review != null && !review.note().isEmpty()) {
            result.put(NOTE, review.note());
        }
        return result;
    }

    /** 建立時由 {@link PhaseReviewService} 寫入專屬資料，這裡只處理之後的編輯。 */
    @Override
    public void save(long formId, JsonNode values) {
        ReviewRow review = mapper.find(formId);
        if (review == null) {
            return;
        }
        if (!forms.getObject().get(formId).team().equals(review.subject())) {
            throw ApiException.invalid("team", "subject_fixed", "階段審查單建立後不能更換產品或專案，請取消後重新建立");
        }
        mapper.updateNote(formId, Texts.orEmpty(values.path(NOTE).asString(null)));
    }

    @Override
    public List<FieldError> findSubmitProblems(long formId) {
        ReviewRow review = mapper.find(formId);
        List<FieldError> problems = new ArrayList<>(PhaseGates.problems(review, gates.run(review)));
        if (!allowsOwner(formId, review.ownerId())) {
            problems.add(new FieldError("owner", "manager_required", "申請人已不是這個團隊的經理，請先移交給目前的經理"));
        }
        return problems;
    }

    @Override
    public void onTransition(long formId, FormEvent event, Long actorId) {
        switch (event) {
            case SUBMIT -> saveResults(formId);
            case RETURN, WITHDRAW -> mapper.clearResults(formId);
            case REJECT -> mapper.close(formId);
            case CANCEL -> {
                saveResults(formId);
                mapper.close(formId);
            }
            default -> {
                // 核准後由內建動作推進階段
            }
        }
    }

    /** 保存當時的結果，單據結束後不隨資料改變。 */
    void saveResults(long formId) {
        mapper.saveResults(formId, json.valueToTree(gates.run(mapper.find(formId))));
    }

    @Override
    public boolean allowsOwner(long formId, long userId) {
        return teams.isManager(mapper.find(formId).subject(), userId);
    }
}
