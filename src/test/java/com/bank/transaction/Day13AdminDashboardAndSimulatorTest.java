package com.bank.transaction;

import com.bank.transaction.dto.auth.LoginRequest;
import com.bank.transaction.model.AccountStatus;
import com.bank.transaction.repository.AccountRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Day13AdminDashboardAndSimulatorTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountRepository accountRepository;

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("Checkpoint 13.1: RBAC Isolation - Standard Users Blocked (403) from Admin & Simulator APIs")
    void testStandardUserBlockedFromAdminAndConcurrencyEndpoints() throws Exception {
        String userJwt = loginAndGetToken("rahul_sharma", "User@123");

        mockMvc.perform(get("/api/admin/system-summary")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/audit-stream")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/admin/accounts/ACC1002/freeze")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/concurrency/run-mandatory-scenario")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/concurrency/run-bidirectional-probe")
                        .header("Authorization", "Bearer " + userJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Checkpoint 13.2: Admin Dashboard System Summary Metrics & AI Insights Telemetry")
    void testAdminSystemSummaryAndAiInsights() throws Exception {
        String adminJwt = loginAndGetToken("admin", "Admin@123");

        mockMvc.perform(get("/api/admin/system-summary")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.systemStatus", is("OPERATIONAL")))
                .andExpect(jsonPath("$.totalUsers", greaterThanOrEqualTo(3)))
                .andExpect(jsonPath("$.totalAccounts", greaterThanOrEqualTo(8)))
                .andExpect(jsonPath("$.totalSystemLiquidity", greaterThan(0.0)))
                .andExpect(jsonPath("$.totalVolumeProcessed", greaterThan(0.0)))
                .andExpect(jsonPath("$.successRatePercent", greaterThan(0.0)));

        mockMvc.perform(get("/api/admin/ai-insights")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overallHealthRating", containsString("OPTIMAL")))
                .andExpect(jsonPath("$.diagnoses", hasSize(5)));
    }

    @Test
    @DisplayName("Checkpoint 13.3: Admin Account Governance - Freeze & Reactivate Lifecycle")
    void testAdminAccountFreezeAndUnfreeze() throws Exception {
        String adminJwt = loginAndGetToken("admin", "Admin@123");

        mockMvc.perform(post("/api/admin/accounts/ACC1002/freeze")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("FROZEN")));

        assertThat(accountRepository.findById("ACC1002").orElseThrow().getStatus())
                .isEqualTo(AccountStatus.FROZEN);

        // Restore ACTIVE status immediately so baseline seed invariants remain clean
        mockMvc.perform(post("/api/admin/accounts/ACC1002/unfreeze")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("ACTIVE")));

        assertThat(accountRepository.findById("ACC1002").orElseThrow().getStatus())
                .isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    @DisplayName("Checkpoint 13.4: Interactive Concurrency Simulator Endpoints (Mandatory + Bidirectional Probe)")
    void testConcurrencySimulatorEndpoints() throws Exception {
        String adminJwt = loginAndGetToken("admin", "Admin@123");

        mockMvc.perform(post("/api/concurrency/run-mandatory-scenario")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.invariantSatisfied", is(true)))
                .andExpect(jsonPath("$.finalBalance", greaterThanOrEqualTo(0.0)))
                .andExpect(jsonPath("$.threadDetails", hasSize(2)));

        MvcResult probeRes = mockMvc.perform(post("/api/concurrency/run-bidirectional-probe?pairs=6")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTransfers", is(12)))
                .andExpect(jsonPath("$.successfulTransfers", is(12)))
                .andExpect(jsonPath("$.deadlocksDetected", is(0)))
                .andExpect(jsonPath("$.balanceConserved", is(true)))
                .andReturn();

        JsonNode probeJson = objectMapper.readTree(probeRes.getResponse().getContentAsString());
        assertThat(probeJson.get("summary").asText()).contains("ZERO DEADLOCKS");
    }

    @Test
    @DisplayName("Checkpoint 13.5: Admin Live Audit Stream & Admin Dashboard Frontend Assets")
    void testAdminAuditStreamAndUiAssets() throws Exception {
        String adminJwt = loginAndGetToken("admin", "Admin@123");

        mockMvc.perform(get("/api/admin/audit-stream?limit=20")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audits", isA(java.util.List.class)))
                .andExpect(jsonPath("$.failures", isA(java.util.List.class)))
                .andExpect(jsonPath("$.failureBreakdown", notNullValue()));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"tab-admin\"")))
                .andExpect(content().string(containsString("id=\"admin-governance-table\"")))
                .andExpect(content().string(containsString("id=\"admin-live-audit-table\"")))
                .andExpect(content().string(containsString("runBidirectionalProbe()")));

        mockMvc.perform(get("/js/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("loadAdminDashboard")))
                .andExpect(content().string(containsString("/api/admin/audit-stream")));
    }
}
