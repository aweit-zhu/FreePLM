package com.freeplm.form;

import com.freeplm.common.NoNullElements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 單據類型的一份設定。locked 由系統決定，使用者可以省略，送出的值不採用。 */
public record FormConfig(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 30) String numberPattern,
        @NotNull NumberReset numberReset,
        @NotNull @Size(max = 100) @NoNullElements @Valid List<Field> fields,
        @NotNull @Size(max = 30) @NoNullElements @Valid List<State> states,
        @NotNull @Size(max = 200) @NoNullElements @Valid List<Transition> transitions,
        @NotNull @Size(max = 50) @NoNullElements @Valid List<Action> actions) {

    public enum NumberReset {
        YEARLY("每年"), MONTHLY("每月"), NEVER("不重新計算");

        private final String label;

        NumberReset(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum RequiredAt {
        CREATE, SUBMIT, OPTIONAL
    }

    /** CLOSE 於單據進入「完成」分類時執行。 */
    public enum ActionEvent {
        SUBMIT("送簽"), APPROVE("核准"), RETURN("退回"), REJECT("否決"), CLOSE("結案");

        private final String label;

        ActionEvent(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** key 省略代表新屬性，由系統產生；同一屬性在各版本的 key 相同。 */
    public record Field(
            @Size(max = 50) String key,
            @NotBlank @Size(max = 100) String label,
            @NotNull FieldType dataType,
            @NotNull RequiredAt requiredAt,
            @Valid FieldOptions options,
            Boolean searchable,
            Boolean locked) {

        public Field {
            options = options == null ? FieldOptions.NONE : options;
            searchable = Boolean.TRUE.equals(searchable);
            locked = Boolean.TRUE.equals(locked);
        }

        /** 可以在表單填寫內容的屬性；附件與內建單據的專屬內容另外處理。 */
        public boolean input() {
            return dataType != FieldType.CORE && dataType != FieldType.ATTACHMENT;
        }
    }

    /** choices 只用於選單，maxLength 用於文字，min 與 max 用於數字。 */
    public record FieldOptions(@Size(max = 200) @NoNullElements List<String> choices, Integer maxLength, BigDecimal min,
            BigDecimal max) {

        static final FieldOptions NONE = new FieldOptions(List.of(), null, null, null);

        public FieldOptions {
            choices = choices == null ? List.of() : choices;
        }
    }

    public record State(@NotBlank @Size(max = 20) String code, @NotBlank @Size(max = 50) String label,
            @NotNull StateCategory category, Boolean locked) {

        public State {
            locked = Boolean.TRUE.equals(locked);
        }
    }

    /** teamRoleId 只用於手動切換。 */
    public record Transition(@NotBlank String from, @NotBlank String to, @NotNull FormEvent event, Long teamRoleId,
            Boolean locked) {

        public Transition {
            locked = Boolean.TRUE.equals(locked);
        }
    }

    /**
     * handler 為已註冊的內建動作代碼，endpointId 為已登記的外部程式，恰填一個。settings 為傳給內建動作的參數。
     * 外部呼叫在事件完成後於背景送出，不影響單據。
     */
    public record Action(@NotNull ActionEvent event, @Size(max = 50) String handler, Long endpointId, Map<String, Object> settings,
            Boolean locked) {

        public Action {
            locked = Boolean.TRUE.equals(locked);
            settings = settings == null ? Map.of() : settings;
        }
    }

    State state(String code) {
        return states.stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow();
    }

    State initialState() {
        return states.stream().filter(s -> s.category() == StateCategory.DRAFT).findFirst().orElseThrow();
    }
}
