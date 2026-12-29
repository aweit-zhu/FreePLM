package com.freeplm.common;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;

/**
 * 集合的內容不可為 null。
 *
 * <p>不使用 {@code Set<@NotNull Long>}：Eclipse 編譯 record 時會重複寫入泛型參數上的註解，執行時發生 AnnotationFormatError。
 */
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = NoNullElements.Validator.class)
public @interface NoNullElements {

    String message() default "不可包含空值";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<NoNullElements, Collection<?>> {
        @Override
        public boolean isValid(Collection<?> value, ConstraintValidatorContext context) {
            return value == null || value.stream().noneMatch(e -> e == null);
        }
    }
}
