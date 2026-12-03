package com.dashboard.platform.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** {@code from <= to}, not in the future, and at most 25 years long (9,132 days). */
@Documented
@Constraint(validatedBy = ValidDateRangeValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidDateRange {

    String message() default "must be a valid date range of at most 25 years that does not end in the future";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
