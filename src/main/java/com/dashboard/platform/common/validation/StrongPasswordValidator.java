package com.dashboard.platform.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class StrongPasswordValidator implements ConstraintValidator<StrongPassword, String> {

    private static final String COMMON_PASSWORDS_RESOURCE = "/security/common-passwords.txt";
    private static final Set<String> COMMON_PASSWORDS = loadCommonPasswords();
    private static final int MIN_DISTINCT_CHARACTERS = 4;

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isEmpty()) {
            return true; // @NotBlank / @Size report missing or short values
        }
        if (value.chars().distinct().count() < MIN_DISTINCT_CHARACTERS) {
            return false;
        }
        return !COMMON_PASSWORDS.contains(value.toLowerCase(Locale.ROOT));
    }

    public static boolean isCommon(String value) {
        return value != null && COMMON_PASSWORDS.contains(value.toLowerCase(Locale.ROOT));
    }

    private static Set<String> loadCommonPasswords() {
        try (InputStream in = StrongPasswordValidator.class.getResourceAsStream(COMMON_PASSWORDS_RESOURCE)) {
            if (in == null) {
                return Set.of();
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                return reader.lines()
                        .map(String::trim)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .map(line -> line.toLowerCase(Locale.ROOT))
                        .collect(Collectors.toUnmodifiableSet());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load " + COMMON_PASSWORDS_RESOURCE, e);
        }
    }
}
