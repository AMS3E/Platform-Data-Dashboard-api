package com.dashboard.platform.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Password strength rule (length is enforced separately with {@code @Size(min = 12, max = 128)}):
 * at least four distinct characters and not one of the bundled common passwords.
 */
@Documented
@Constraint(validatedBy = StrongPasswordValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface StrongPassword {

    String message() default "is too easy to guess; choose a longer, less common password";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
