package com.freeplm.part;

import com.freeplm.integration.ProgramOutput;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.WorkflowProgram;
import com.freeplm.part.DuplicateMapper.MatchKind;
import com.freeplm.part.DuplicateService.MatchView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 重複料號檢查。送簽後才出現的相同或相似零件也會查出；尚未放行或說明時退回。
 * 已說明的相似零件視為通過，並回傳數量，讓流程可以增加確認的關卡。
 */
@Component
class DuplicateCheckProgram implements WorkflowProgram {

    private static final int MAX_LISTED = 10;

    private final PartService parts;

    DuplicateCheckProgram(PartService parts) {
        this.parts = parts;
    }

    @Override
    public String code() {
        return "DUPLICATE_CHECK";
    }

    @Override
    public String label() {
        return "重複料號檢查";
    }

    @Override
    public String description() {
        return "檢查單據中要發行或改版的零件。有相同或相似的零件還沒放行或說明時退回；已說明的列在簽核歷程。適用 Item Change 與 ECN。";
    }

    @Override
    public List<ProgramOutput> outputs() {
        return List.of(new ProgramOutput("similarParts", "相似零件數", ProgramOutput.Type.NUMBER));
    }

    @Override
    public ProgramResponse run(ProgramRequest request) {
        List<JsonNode> items = request.payload().path("items").valueStream()
                .filter(i -> i.path("kind").asString("").equals("PART") && List.of("RELEASE", "REVISE").contains(i.path("action").asString("")))
                .toList();
        if (items.isEmpty()) {
            return new ProgramResponse(ProgramResult.PASS, "單據沒有要發行或改版的零件，不需要檢查", Map.of("similarParts", 0));
        }
        List<String> problems = new ArrayList<>();
        List<String> explained = new ArrayList<>();
        for (JsonNode item : items) {
            String number = item.path("number").asString();
            for (MatchView m : parts.duplicates(item.path("id").asLong()).matches()) {
                boolean exact = m.part().kind() == MatchKind.EXACT;
                String pair = number + " 與 " + m.part().partNumber() + (exact ? " 完全相同" : " 相似");
                if (!DuplicateService.isExplained(m)) {
                    problems.add(pair + (exact ? "，尚未放行" : "，尚未填寫理由"));
                } else {
                    explained.add(pair);
                }
            }
        }
        if (!problems.isEmpty()) {
            return new ProgramResponse(ProgramResult.RETURN, list(problems) + "。請到零件頁處理後重新送簽", Map.of());
        }
        return new ProgramResponse(ProgramResult.PASS, explained.isEmpty() ? "已檢查 " + items.size() + " 個零件，沒有相同或相似的零件"
                : list(explained) + "，皆已說明或放行", Map.of("similarParts", explained.size()));
    }

    private static String list(List<String> texts) {
        return texts.stream().limit(MAX_LISTED).collect(Collectors.joining("；"))
                + (texts.size() > MAX_LISTED ? "；另有 " + (texts.size() - MAX_LISTED) + " 項" : "");
    }
}
