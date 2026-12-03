package com.dashboard.platform;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Actuator endpoints (served on the internal management port in production; on the main port here so MockMvc can
 * reach them): health and info are open for container probes, everything else requires an administrator.
 */
@TestPropertySource(properties = "management.server.port=")
class ActuatorSecurityIntegrationTest extends AbstractIntegrationTest {

    @Test
    void healthIsOpenForProbes() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void metricsRequireAnAdministrator() throws Exception {
        mockMvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/metrics").header("Authorization", registerAndLogin().bearer()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/metrics").header("Authorization", registerAndLoginAdmin().bearer()))
                .andExpect(status().isOk());
    }
}
