package br.com.discstrike.auth.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.com.discstrike.shared.ServerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@ServerIntegrationTest
@ActiveProfiles("staging")
class StagingMetricsAccessIT {

    private static final String PROXY = "172.20.0.3";

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "0:0:0:0:0:0:0:1"})
    void showsMetricsToTheServerHostWithoutCreatingASession(String address) throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/metrics").with(from(address)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.names", hasItems("jvm.memory.used", "hikaricp.connections.active")))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/metrics", "/actuator/metrics/jvm.memory.used"})
    void refusesMetricsThroughTheProxyEvenWithForgedHeaders(String path) throws Exception {
        mockMvc.perform(get(path).with(from(PROXY))
                        .header("X-Forwarded-For", "127.0.0.1")
                        .header("Forwarded", "for=127.0.0.1"))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/env", "/actuator/heapdump", "/actuator/threaddump",
        "/actuator/loggers", "/actuator/configprops"})
    void keepsSensitiveEndpointsClosedEvenToTheServerHost(String path) throws Exception {
        mockMvc.perform(get(path).with(from("127.0.0.1"))).andExpect(status().isUnauthorized());
    }

    @Test
    void metricsAreReadOnly() throws Exception {
        mockMvc.perform(post("/actuator/metrics").with(from("127.0.0.1"))).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void reportsHealthWithoutInternalDetails(String path) throws Exception {
        mockMvc.perform(get(path).with(from(PROXY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }
}
