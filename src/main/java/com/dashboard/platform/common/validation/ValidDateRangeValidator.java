package com.dashboard.platform.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

public class ValidDateRangeValidator implements ConstraintValidator<ValidDateRange, DateRangeRequest> {

    /** 25 years: enough for a YouTube channel's whole history (YouTube started in 2005). */
    static final long MAX_DAYS = 9_132;

    @Override
    public boolean isValid(DateRangeRequest value, ConstraintValidatorContext context) {
        if (value == null || value.from() == null || value.to() == null) {
            return true; // @NotNull on the components reports missing values
        }
        // Allow "tomorrow" in UTC so users east of UTC can include their local today.
        LocalDate latest = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        return !value.from().isAfter(value.to())
                && !value.to().isAfter(latest)
                && ChronoUnit.DAYS.between(value.from(), value.to()) < MAX_DAYS;
    }
}
