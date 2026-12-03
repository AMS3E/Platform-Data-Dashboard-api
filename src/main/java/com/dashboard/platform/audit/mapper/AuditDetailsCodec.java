package com.dashboard.platform.audit.mapper;

import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Converts audit details between a JSON column and a map; used by {@link AuditLogMapper} and the service. */
@Component
@RequiredArgsConstructor
public class AuditDetailsCodec {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final JsonMapper jsonMapper;

    public String toJson(Map<String, Object> details) {
        return details == null || details.isEmpty() ? "{}" : jsonMapper.writeValueAsString(details);
    }

    public Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        return jsonMapper.readValue(json, MAP_TYPE);
    }
}
