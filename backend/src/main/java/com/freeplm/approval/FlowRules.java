package com.freeplm.approval;

import com.freeplm.approval.Flow.Assignee;
import com.freeplm.approval.Flow.Condition;
import com.freeplm.approval.Flow.Match;
import com.freeplm.approval.Flow.Operator;
import com.freeplm.approval.Flow.Rule;
import com.freeplm.approval.Flow.Source;
import com.freeplm.approval.Flow.Step;
import com.freeplm.approval.Flow.StepKind;
import com.freeplm.approval.Flow.WaitMode;
import com.freeplm.approval.FlowOptions.Program;
import com.freeplm.common.ApiException.FieldError;
import com.freeplm.common.Decimals;
import com.freeplm.form.FieldType;
import com.freeplm.form.FormConfig;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.integration.ProgramOutput;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import org.springframework.stereotype.Component;

/** 發布流程前的檢查，一次列出所有問題。 */
@Component
class FlowRules {

    private final FlowOptions options;

    FlowRules(FlowOptions options) {
        this.options = options;
    }

    List<FieldError> check(List<Step> steps, String typeCode, FormConfig form, LongPredicate userActive) {
        List<FieldError> errors = new ArrayList<>();
        if (steps.stream().noneMatch(s -> s.kind() == StepKind.MANUAL && s.condition() == null)) {
            errors.add(new FieldError("steps", "manual_step_required", "至少要有一個「一律需要」的人工關卡"));
        }
        Set<Long> roles = options.roles().keySet();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            String path = "steps[" + i + "]";
            if (!names.add(s.name())) {
                errors.add(new FieldError(path + ".name", "duplicate_name", "關卡名稱「" + s.name() + "」重複"));
            }
            if (s.kind() == StepKind.MANUAL) {
                checkAssignees(s, path, roles, userActive, errors);
            } else {
                checkProgram(s, path, errors);
            }
        }
        errors.addAll(checkConditions(steps, typeCode, form));
        return errors;
    }

    private static void checkAssignees(Step s, String path, Set<Long> roles, LongPredicate userActive, List<FieldError> errors) {
        if (s.assignees().isEmpty()) {
            errors.add(new FieldError(path + ".assignees", "assignee_required", "「" + s.name() + "」需要指定簽核人"));
        }
        Set<Assignee> seen = new HashSet<>();
        for (Assignee a : s.assignees()) {
            boolean valid = (a.teamRoleId() == null) != (a.userId() == null)
                    && (a.userId() == null ? roles.contains(a.teamRoleId()) : userActive.test(a.userId()));
            if (!valid) {
                errors.add(new FieldError(path + ".assignees", "invalid_assignee", "「" + s.name() + "」的簽核人不存在或已停用"));
            } else if (!seen.add(new Assignee(a.teamRoleId(), a.userId(), null))) {
                errors.add(new FieldError(path + ".assignees", "duplicate_assignee", "「" + s.name() + "」的簽核人重複"));
            }
        }
    }

    private void checkProgram(Step s, String path, List<FieldError> errors) {
        Program program = options.program(s);
        if (program == null || !program.active()) {
            errors.add(new FieldError(path + ".program", "program_unavailable", "「" + s.name() + "」需要選擇使用中的程式"));
        } else if (s.endpointId() == null && s.waitMode() == WaitMode.CALLBACK) {
            errors.add(new FieldError(path + ".waitMode", "invalid_wait_mode", "「" + s.name() + "」使用內建程式，不能等待回呼"));
        }
    }

    /** 條件只能引用單據已有的屬性，以及排在前面的程式關卡。 */
    List<FieldError> checkConditions(List<Step> steps, String typeCode, FormConfig form) {
        List<FieldError> errors = new ArrayList<>();
        Map<String, Field> fields = new HashMap<>();
        form.fields().stream().filter(Field::stored).forEach(f -> fields.put(f.key(), f));
        Set<String> facts = new HashSet<>();
        options.facts(typeCode).forEach(f -> facts.add(f.key()));
        Map<String, Step> before = new HashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            Condition c = s.condition();
            if (c != null) {
                String path = "steps[" + i + "].condition";
                if (c.match() == Match.ALL && c.rules().size() > 1 && c.rules().stream().anyMatch(r -> r.source() == Source.ADD_APPROVAL)) {
                    errors.add(new FieldError(path, "invalid_condition",
                            "「" + s.name() + "」的「程式要求加簽」不能與其他條件同時要求全部符合，否則可能略過加簽"));
                }
                for (Rule r : c.rules()) {
                    String problem = problem(r, fields, facts, before);
                    if (problem != null) {
                        errors.add(new FieldError(path, "invalid_condition", "「" + s.name() + "」的條件" + problem));
                    }
                }
            }
            if (s.kind() == StepKind.PROGRAM) {
                before.put(s.key(), s);
            }
        }
        return errors;
    }

    private String problem(Rule r, Map<String, Field> fields, Set<String> facts, Map<String, Step> before) {
        switch (r.source()) {
            case FACT -> {
                return facts.contains(r.key()) ? null : "使用了不存在的項目特性";
            }
            case FIELD -> {
                Field f = fields.get(r.key());
                return f == null ? "使用了單據沒有的屬性，或不能用於判斷的屬性" : problem(r, kind(f.dataType()), f.label());
            }
            default -> {
                Step program = before.get(r.step());
                if (program == null) {
                    return "使用程式結果，但前面沒有對應的程式關卡";
                }
                if (r.source() == Source.ADD_APPROVAL) {
                    return null;
                }
                Program info = options.program(program);
                ProgramOutput output = info == null ? null
                        : info.outputs().stream().filter(o -> o.key().equals(r.key())).findFirst().orElse(null);
                return output == null ? "使用了「" + program.name() + "」沒有提供的回傳值" : problem(r, switch (output.type()) {
                    case NUMBER -> FieldType.NUMBER;
                    case TEXT -> FieldType.TEXT;
                    case BOOLEAN -> FieldType.SELECT;
                }, output.label());
            }
        }
    }

    private static FieldType kind(FieldType type) {
        return switch (type) {
            case TEXT, LONG_TEXT -> FieldType.TEXT;
            case NUMBER, DATE, SELECT -> type;
            // 引用其他資料的屬性只能判斷是否填寫
            default -> FieldType.CORE;
        };
    }

    private static String problem(Rule r, FieldType type, String label) {
        Operator o = r.operator();
        if (o == null) {
            return "沒有選擇「" + label + "」的比較方式";
        }
        if (!o.needsValue()) {
            return null;
        }
        boolean allowed = switch (type) {
            case NUMBER, DATE -> o != Operator.CONTAINS;
            case TEXT -> !o.ordered();
            case SELECT -> o == Operator.EQ || o == Operator.NE;
            default -> false;
        };
        if (!allowed) {
            return "不能以「" + o.label + "」比較「" + label + "」";
        }
        if (r.value() == null || r.value().isBlank()) {
            return "沒有填寫「" + label + "」的比較內容";
        }
        if (type == FieldType.NUMBER && Decimals.parse(r.value().strip()) == null) {
            return "「" + label + "」的比較內容須為數字";
        }
        if (type == FieldType.DATE) {
            try {
                LocalDate.parse(r.value().strip());
            } catch (DateTimeParseException e) {
                return "「" + label + "」的比較內容須為日期";
            }
        }
        return null;
    }
}
