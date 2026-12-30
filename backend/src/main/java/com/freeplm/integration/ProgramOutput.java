package com.freeplm.integration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/** 程式會回傳、可供後續關卡判斷的一個數值。 */
public record ProgramOutput(
        @NotBlank @Size(max = 50) @Pattern(regexp = "[A-Za-z][A-Za-z0-9_]*", message = "須以英文開頭，只能使用英數字與底線") String key,
        @NotBlank @Size(max = 100) String label,
        @NotNull Type type) {

    public enum Type {
        NUMBER, TEXT, BOOLEAN
    }

    public boolean accepts(JsonNode value) {
        return value != null && switch (type) {
            case NUMBER -> value.isNumber();
            case TEXT -> value.isString();
            case BOOLEAN -> value.isBoolean();
        };
    }
}
