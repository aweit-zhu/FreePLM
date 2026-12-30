package com.freeplm.approval;

import com.freeplm.common.NoNullElements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 簽核流程的設定內容。 */
final class Flow {

    enum StepKind {
        MANUAL, PROGRAM
    }

    /** ANY 為或簽，ALL 為會簽。 */
    enum Mode {
        ANY, ALL
    }

    enum WaitMode {
        IMMEDIATE, CALLBACK
    }

    enum Match {
        ALL, ANY
    }

    /** ADD_APPROVAL 為先前的程式要求加簽；OUTPUT 為先前程式回傳的數值；FACT 為受影響項目的特性。 */
    enum Source {
        FIELD, FACT, ADD_APPROVAL, OUTPUT
    }

    enum Operator {
        EQ("等於"), NE("不等於"), GT("大於"), GE("大於或等於"), LT("小於"), LE("小於或等於"), CONTAINS("包含"),
        EMPTY("沒有填寫"), NOT_EMPTY("有填寫");

        final String label;

        Operator(String label) {
            this.label = label;
        }

        boolean needsValue() {
            return this != EMPTY && this != NOT_EMPTY;
        }

        boolean ordered() {
            return this == GT || this == GE || this == LT || this == LE;
        }
    }

    /** 恰填一個。userName 只供顯示。 */
    record Assignee(Long teamRoleId, Long userId, String userName) {
    }

    /** step 為先前程式關卡的 key；key 為屬性、特性或回傳值的代碼。 */
    record Rule(@NotNull Source source, @Size(max = 20) String step, @Size(max = 50) String key, Operator operator,
            @Size(max = 500) String value) {
    }

    record Condition(@NotNull Match match, @NotNull @Size(min = 1, max = 20) @NoNullElements @Valid List<Rule> rules) {
    }

    /** 人工關卡使用 mode 與 assignees；程式關卡使用 handler 或 endpointId，以及 waitMode。condition 為空代表一律需要。 */
    record Step(@NotBlank @Pattern(regexp = "[a-z0-9]{1,20}") String key, @NotBlank @Size(max = 100) String name,
            @NotNull StepKind kind, Mode mode, @Size(max = 20) @NoNullElements List<Assignee> assignees,
            @Size(max = 50) String handler, Long endpointId, WaitMode waitMode, @NotNull @Min(1) @Max(365) Integer dueDays,
            @Valid Condition condition) {

        /** 移除與種類無關的內容。 */
        Step {
            if (kind == StepKind.MANUAL) {
                mode = mode == null ? Mode.ANY : mode;
                assignees = assignees == null ? List.of() : assignees;
                handler = null;
                endpointId = null;
                waitMode = null;
            } else if (kind == StepKind.PROGRAM) {
                mode = null;
                assignees = List.of();
                handler = endpointId != null || handler != null && handler.isBlank() ? null : handler;
                waitMode = waitMode == null ? WaitMode.IMMEDIATE : waitMode;
            }
        }
    }

    private Flow() {
    }
}
