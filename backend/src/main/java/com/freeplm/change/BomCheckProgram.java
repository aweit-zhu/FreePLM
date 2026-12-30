package com.freeplm.change;

import com.freeplm.change.ChangeMapper.Action;
import com.freeplm.change.ChangeMapper.ChangeForm;
import com.freeplm.change.ChangeMapper.Item;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.integration.ProgramOutput;
import com.freeplm.integration.ProgramResult;
import com.freeplm.integration.WorkflowProgram;
import com.freeplm.version.VersionKind;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * BOM 完整性檢查。子零件沒有發行或已停用時退回；自製零件沒有生效的 BOM 時可能是刻意的，
 * 因此視為通過並回傳數量，讓流程可以增加確認的關卡。
 */
@Component
class BomCheckProgram implements WorkflowProgram {

    private static final int MAX_LISTED = 10;

    private final ChangeMapper mapper;
    private final ReleaseValidator validator;

    BomCheckProgram(ChangeMapper mapper, ReleaseValidator validator) {
        this.mapper = mapper;
        this.validator = validator;
    }

    @Override
    public String code() {
        return "BOM_CHECK";
    }

    @Override
    public String label() {
        return "BOM 完整性檢查";
    }

    @Override
    public String description() {
        return "逐階檢查單據中要發行或改版的 BOM。子零件尚未發行或已停用時退回；自製零件缺少 BOM 時列在簽核歷程。適用 BOM Apply 與 ECN。";
    }

    @Override
    public List<ProgramOutput> outputs() {
        return List.of(new ProgramOutput("missingBoms", "缺少 BOM 的自製零件數", ProgramOutput.Type.NUMBER));
    }

    @Override
    @Transactional(readOnly = true)
    public ProgramResponse run(ProgramRequest request) {
        List<Item> items = mapper.findItems(request.formId());
        List<Item> boms = items.stream().filter(i -> i.kind() == VersionKind.BOM && i.action() != Action.OBSOLETE).toList();
        if (boms.isEmpty()) {
            return new ProgramResponse(ProgramResult.PASS, "單據沒有要發行或改版的 BOM，不需要檢查", Map.of("missingBoms", 0));
        }
        ChangeForm form = mapper.findForm(request.formId());
        LocalDate date = ReleaseValidator.effectiveDate(form);
        List<String> problems = validator.checkBomParts(items, date).stream().map(FieldError::message).distinct().toList();
        if (!problems.isEmpty()) {
            return new ProgramResponse(ProgramResult.RETURN, list(problems), Map.of());
        }
        TreeSet<String> missing = new TreeSet<>();
        boms.forEach(b -> missing.addAll(mapper.findPartsWithoutBom(request.formId(), b.revisionId(), date)));
        return new ProgramResponse(ProgramResult.PASS, missing.isEmpty() ? "已檢查 " + boms.size() + " 份 BOM，子零件都已發行，自製零件都有 BOM"
                : "自製零件 " + list(List.copyOf(missing)) + " 沒有生效的 BOM，請確認是否需要建立", Map.of("missingBoms", missing.size()));
    }

    private static String list(List<String> texts) {
        return texts.stream().limit(MAX_LISTED).collect(Collectors.joining("；"))
                + (texts.size() > MAX_LISTED ? "；另有 " + (texts.size() - MAX_LISTED) + " 項" : "");
    }
}
