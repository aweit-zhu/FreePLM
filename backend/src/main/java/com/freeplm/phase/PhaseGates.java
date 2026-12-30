package com.freeplm.phase;

import com.freeplm.common.ApiException.FieldError;
import com.freeplm.phase.PhaseMapper.GateKind;
import com.freeplm.phase.PhaseMapper.GateRow;
import com.freeplm.phase.PhaseMapper.ReviewRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** 進入階段的檢查項目。自動檢查每次以目前的資料執行。 */
@Component
class PhaseGates {

    /**
     * 一個檢查項目的結果，送簽時保存於單據。problems 為自動檢查未通過的原因；teamRole 為人工確認的負責角色，
     * 尚未確認時 confirmedBy 為 null。
     */
    record CheckResult(long itemId, GateKind kind, String description, boolean required, boolean passed, List<String> problems,
            String teamRole, String confirmedBy, Instant confirmedAt, String note) {
    }

    private final PhaseMapper mapper;

    PhaseGates(PhaseMapper mapper) {
        this.mapper = mapper;
    }

    List<CheckResult> run(ReviewRow review) {
        return mapper.findGates(review.formId()).stream().map(g -> run(review, g)).toList();
    }

    private CheckResult run(ReviewRow review, GateRow g) {
        List<String> problems = g.kind() == GateKind.AUTO ? check(PhaseCheck.valueOf(g.checkCode()), review) : List.of();
        boolean passed = g.kind() == GateKind.AUTO ? problems.isEmpty() : g.confirmedBy() != null;
        return new CheckResult(g.id(), g.kind(), g.description(), g.required(), passed, problems, g.teamRole(), g.confirmedBy(),
                g.confirmedAt(), g.note());
    }

    private List<String> check(PhaseCheck check, ReviewRow review) {
        return switch (check) {
            case FINISHED_BOM_RELEASED -> mapper.hasFinishedPart(review.productId())
                    ? mapper.findUnreleasedBoms(review.productId()) : List.of("尚未設定成品料號");
            case DEDICATED_PARTS_RELEASED -> mapper.findUnreleasedParts(review.productId());
            case DOCUMENTS_RELEASED -> mapper.findUnreleasedDocuments(review.productId());
            case PRODUCT_TEAMS_READY -> mapper.findIncompleteTeams(review.projectId());
            case NO_OPEN_FORMS -> mapper.findOtherOpenForms(review.projectId(), review.formId());
        };
    }

    /** 必要項目須全部通過；其他項目未完成，或退回前一階段時，須填寫說明。 */
    static List<FieldError> problems(ReviewRow review, List<CheckResult> results) {
        List<FieldError> errors = new ArrayList<>();
        results.stream().filter(r -> r.required() && !r.passed()).forEach(r -> errors.add(new FieldError("checks." + r.itemId(),
                "check_failed", "「" + r.description() + "」尚未通過："
                        + (r.kind() == GateKind.AUTO ? String.join("、", r.problems()) : "須由" + r.teamRole() + "確認"))));
        if (review.note().isBlank()) {
            if (review.backward()) {
                errors.add(new FieldError("attributes.note", "reason_required", "退回前一階段時須填寫原因"));
            }
            List<String> open = results.stream().filter(r -> !r.required() && !r.passed()).map(CheckResult::description).toList();
            if (!open.isEmpty()) {
                errors.add(new FieldError("attributes.note", "note_required", "請說明未完成的項目：" + String.join("、", open)));
            }
        }
        return errors;
    }
}
