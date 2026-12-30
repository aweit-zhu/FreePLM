package com.freeplm.approval;

import com.freeplm.approval.Flow.Condition;
import com.freeplm.approval.Flow.Match;
import com.freeplm.approval.Flow.Operator;
import com.freeplm.approval.Flow.Rule;
import com.freeplm.approval.Flow.Source;
import com.freeplm.form.FormConfig.Field;
import com.freeplm.form.FormReader.FormInfo;
import com.freeplm.integration.ProgramResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/** 判斷關卡條件。只比較已定義的欄位與運算子，不執行任意運算式。 */
final class Conditions {

    /** 先前程式關卡的結果。ran 為 false 代表該關卡被略過；output 為 null 代表沒有回傳值，例如由人工判定。 */
    record Outcome(String name, boolean ran, ProgramResult result, JsonNode output) {
    }

    /** 判斷所需的資料。programs 以關卡 key 查詢，factLabels 為項目特性的名稱。 */
    record Context(FormInfo form, Map<String, Outcome> programs, Predicate<String> fact, Function<String, String> factLabel) {
    }

    private Conditions() {
    }

    /** 不符合時回傳說明，符合時為 null。無法判斷時視為符合，避免略過應有的簽核。 */
    static String unmetReason(Condition condition, Context context) {
        if (condition == null) {
            return null;
        }
        List<Rule> unmet = condition.rules().stream().filter(r -> !test(r, context)).toList();
        boolean met = condition.match() == Match.ALL ? unmet.isEmpty() : unmet.size() < condition.rules().size();
        return met ? null : "條件不符合：" + unmet.stream().map(r -> describe(r, context)).collect(Collectors.joining("、"));
    }

    private static boolean test(Rule r, Context c) {
        return switch (r.source()) {
            case FACT -> c.fact().test(r.key());
            case FIELD -> compare(r, c.form().attributes().get(r.key()));
            case ADD_APPROVAL -> {
                Outcome o = c.programs().get(r.step());
                yield o != null && o.result() == ProgramResult.ADD_APPROVAL;
            }
            case OUTPUT -> {
                Outcome o = c.programs().get(r.step());
                if (o == null || !o.ran()) {
                    yield false;
                }
                yield o.output() == null || !o.output().has(r.key()) || compare(r, o.output().get(r.key()));
            }
        };
    }

    private static boolean compare(Rule r, JsonNode actual) {
        Operator o = r.operator();
        if (actual == null || actual.isNull()) {
            return o == Operator.EMPTY || o == Operator.NE;
        }
        if (!o.needsValue()) {
            return o == Operator.NOT_EMPTY;
        }
        String expected = r.value().strip();
        if (o == Operator.CONTAINS) {
            return actual.asString().contains(expected);
        }
        int order = actual.isNumber() ? actual.decimalValue().compareTo(new BigDecimal(expected)) : actual.asString().compareTo(expected);
        return switch (o) {
            case EQ -> order == 0;
            case NE -> order != 0;
            case GT -> order > 0;
            case GE -> order >= 0;
            case LT -> order < 0;
            default -> order <= 0;
        };
    }

    private static String describe(Rule r, Context c) {
        if (r.source() == Source.FACT) {
            return c.factLabel().apply(r.key());
        }
        if (r.source() == Source.ADD_APPROVAL) {
            Outcome o = c.programs().get(r.step());
            return "「" + (o == null ? r.step() : o.name()) + "」要求加簽";
        }
        String label;
        JsonNode actual;
        if (r.source() == Source.FIELD) {
            label = c.form().config().fields().stream().filter(f -> f.key().equals(r.key())).map(Field::label).findFirst()
                    .orElse(r.key());
            actual = c.form().attributes().get(r.key());
        } else {
            Outcome o = c.programs().get(r.step());
            if (o == null || !o.ran()) {
                return "「" + (o == null ? r.step() : o.name()) + "」已略過";
            }
            label = "「" + o.name() + "」的 " + r.key();
            actual = o.output().get(r.key());
        }
        return label + " " + r.operator().label + (r.operator().needsValue() ? " " + r.value() : "")
                + "（目前為" + (actual == null || actual.isNull() ? "空白" : " " + actual.asString()) + "）";
    }
}
