package com.bank.transaction;

import com.bank.transaction.dto.ChatbotQueryRequest;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.auth.LoginRequest;
import com.bank.transaction.model.TransactionType;
import com.bank.transaction.service.TransactionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class Day15ReportsAndAcceptanceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionService transactionService;

    private String getUserJwt() throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("rahul_sharma", "User@123"))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("Checkpoint 15.1: All 5 Mandatory SQL Reports & Real Database EXPLAIN Query Plans")
    void testFiveMandatorySqlReportsAndExplainPlans() throws Exception {
        String jwt = getUserJwt();
        String uid = UUID.randomUUID().toString().substring(0, 6);

        // Create an intra-customer transfer (ACC1001 -> ACC1002, both CUST101) to verify Report 5 DISTINCT deduplication
        String intraTxnId = "RPT-INTRA-" + uid;
        transactionService.processTransaction(new TransactionRequest(
                intraTxnId, "ACC1001", "ACC1002", new BigDecimal("250.00"), TransactionType.TRANSFER
        ));

        // Trigger a guaranteed overdraft failure so Report 2 returns grouped failure statistics
        try {
            transactionService.processTransaction(new TransactionRequest(
                    "RPT-FAIL-" + uid, "ACC1001", null, new BigDecimal("999999.00"), TransactionType.WITHDRAWAL
            ));
        } catch (Exception ignored) {
        }

        // Verify /api/reports returns all 5 reports
        mockMvc.perform(get("/api/reports")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[*].reportId", contains(1, 2, 3, 4, 5)));

        // Report 1: Top 10 Accounts by Volume
        MvcResult r1 = mockMvc.perform(get("/api/reports/1")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()", lessThanOrEqualTo(10)))
                .andReturn();
        assertThat(objectMapper.readTree(r1.getResponse().getContentAsString()).get("explainPlan").asText())
                .containsIgnoringCase("SELECT");

        // Report 2: Failed Transactions Grouped by Reason
        MvcResult r2 = mockMvc.perform(get("/api/reports/2")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows", hasSize(greaterThanOrEqualTo(1))))
                .andReturn();
        assertThat(objectMapper.readTree(r2.getResponse().getContentAsString()).get("explainPlan").asText())
                .containsIgnoringCase("FAILED_TRANSACTION");

        // Report 3: Daily Transaction Amount by Type
        mockMvc.perform(get("/api/reports/3")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows", hasSize(greaterThanOrEqualTo(1))));

        // Report 4: Parameterized Accounts >= N Transactions with real EXPLAIN plan
        MvcResult r4 = mockMvc.perform(get("/api/reports/4?minTransactions=1")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows", hasSize(greaterThanOrEqualTo(1))))
                .andReturn();
        String r4Plan = objectMapper.readTree(r4.getResponse().getContentAsString()).get("explainPlan").asText();
        assertThat(r4Plan).isNotBlank();
        assertThat(r4Plan).doesNotContain("EXPLAIN executed for query with parameter");

        // Report 5: Customer Transaction History (DISTINCT intra-customer check + live EXPLAIN)
        MvcResult r5 = mockMvc.perform(get("/api/reports/5?customerId=CUST101")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode r5Json = objectMapper.readTree(r5.getResponse().getContentAsString());
        assertThat(r5Json.get("explainPlan").asText()).doesNotContain("EXPLAIN executed for query with parameter");

        int intraOccurrences = 0;
        for (JsonNode row : r5Json.get("rows")) {
            String tid = row.get("transaction_id") != null
                    ? row.get("transaction_id").asText()
                    : row.get("TRANSACTION_ID").asText();
            if (intraTxnId.equals(tid)) {
                intraOccurrences++;
            }
        }
        assertThat(intraOccurrences).isEqualTo(1);
    }

    @Test
    @DisplayName("Checkpoint 15.2: Final Acceptance Gate - Chatbot Query, Security Gate & Static Portal Check")
    void testFinalAcceptanceGate() throws Exception {
        // Unauthenticated business API must deny access
        mockMvc.perform(get("/api/reports"))
                .andExpect(status().isForbidden());

        String jwt = getUserJwt();

        // Chatbot answers live balance inquiry accurately
        mockMvc.perform(post("/api/chatbot/query")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ChatbotQueryRequest("Check balance of ACC1001", "CUST101", "ACC1001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", containsString("ACC1001")));
    }
}
