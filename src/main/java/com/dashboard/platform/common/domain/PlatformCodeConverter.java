package com.dashboard.platform.common.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores {@link PlatformCode} in {@code platform_id SMALLINT} columns (FK to the seeded platforms table). */
@Converter
public class PlatformCodeConverter implements AttributeConverter<PlatformCode, Short> {

    @Override
    public Short convertToDatabaseColumn(PlatformCode attribute) {
        return attribute == null ? null : attribute.id();
    }

    @Override
    public PlatformCode convertToEntityAttribute(Short dbData) {
        return dbData == null ? null : PlatformCode.fromId(dbData);
    }
}
