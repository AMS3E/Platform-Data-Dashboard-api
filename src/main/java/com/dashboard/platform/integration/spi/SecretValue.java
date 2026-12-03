package com.dashboard.platform.integration.spi;

import java.util.Objects;

/** Wraps a token or secret so it can never leak through toString(), logs or JSON serialization. */
public final class SecretValue {

    private final String value;

    private SecretValue(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    public static SecretValue of(String value) {
        return new SecretValue(value);
    }

    public static SecretValue ofNullable(String value) {
        return value == null || value.isEmpty() ? null : new SecretValue(value);
    }

    /** Returns the raw secret. Only HTTP clients and the credential cipher should call this. */
    public String reveal() {
        return value;
    }

    @Override
    public String toString() {
        return "***";
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SecretValue other && value.equals(other.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }
}
