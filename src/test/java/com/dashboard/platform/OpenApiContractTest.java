package com.dashboard.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * The generated OpenAPI document lists the dashboard's endpoints. The document is also written to
 * {@code build/openapi.json}, from which {@code docs/openapi.json} is refreshed.
 */
class OpenApiContractTest extends AbstractIntegrationTest {

    @Test
    void documentListsTheDashboardEndpoints() throws Exception {
        String json = mockMvc.perform(MockMvcRequestBuilders.get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> paths = JsonPath.read(json, "$.paths");
        assertThat(paths).containsKeys("/api/accounts/{id}/audience", "/api/activity", "/api/analytics/content",
                "/api/analytics/overview", "/api/accounts/{id}/metrics", "/api/integrations");
        assertThat(JsonPath.<java.util.List<String>>read(json,
                "$.paths['/api/analytics/content'].get.parameters[*].name")).contains("q", "sort");
        Files.writeString(Path.of("build", "openapi.json"), json, StandardCharsets.UTF_8);
    }
}
