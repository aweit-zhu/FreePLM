package com.freeplm.form;

import com.freeplm.form.FormConfig.NumberReset;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 單據編號格式，例如 IC-{YYYY}{MM}-{SEQ:4}。 */
final class NumberPattern {

    private static final Pattern TOKEN = Pattern.compile("\\{(YYYY|MM|SEQ:([1-8]))}");
    private static final Pattern FIXED = Pattern.compile("[A-Za-z0-9_-]*");

    private NumberPattern() {
    }

    /** 格式不能使用的原因，可以使用時為 null。 */
    static String problem(String pattern, NumberReset reset) {
        String fixed = TOKEN.matcher(pattern).replaceAll("");
        if (!FIXED.matcher(fixed).matches()) {
            return "編號格式只能使用英數字、-、_，以及 {YYYY}、{MM}、{SEQ:位數}（1 至 8）";
        }
        if (TOKEN.matcher(pattern).results().filter(m -> m.group(2) != null).count() != 1) {
            return "編號格式必須剛好包含一個流水號，例如 {SEQ:4}";
        }
        if (reset != NumberReset.NEVER && !pattern.contains("{YYYY}")) {
            return "流水號會重新計算，編號格式須包含 {YYYY}，否則會重複";
        }
        if (reset == NumberReset.MONTHLY && !pattern.contains("{MM}")) {
            return "流水號每月重新計算，編號格式須包含 {MM}，否則會重複";
        }
        return null;
    }

    /** 流水號的計算期間，不重新計算時為空白。 */
    static String period(NumberReset reset, LocalDate date) {
        return switch (reset) {
            case YEARLY -> "%04d".formatted(date.getYear());
            case MONTHLY -> "%04d%02d".formatted(date.getYear(), date.getMonthValue());
            case NEVER -> "";
        };
    }

    static String format(String pattern, LocalDate date, long sequence) {
        return TOKEN.matcher(pattern).replaceAll(m -> Matcher.quoteReplacement(switch (m.group(1)) {
            case "YYYY" -> "%04d".formatted(date.getYear());
            case "MM" -> "%02d".formatted(date.getMonthValue());
            default -> ("%0" + m.group(2) + "d").formatted(sequence);
        }));
    }
}
