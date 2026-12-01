package com.bank.transaction;

import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.auth.LoginRequest;
import com.bank.transaction.dto.auth.RegisterUserRequest;
import com.bank.transaction.model.TransactionType;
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

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class Day12UserPortalTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("Checkpoint 12.1: Static User Portal HTML/JS/CSS Assets Served Without Auth Block")
    void testUserPortalAssetsServed() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"auth-portal\"")))
                .andExpect(content().string(containsString("id=\"tab-portal\"")))
                .andExpect(content().string(containsString("id=\"quick-txn-modal\"")))
                .andExpect(content().string(containsString("id=\"full-history-table\"")));

        mockMvc.perform(get("/js/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/api/accounts/my")))
                .andExpect(content().string(containsString("/api/transactions/history")));

        mockMvc.perform(get("/css/styles.css"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(".hero-balance-card")));
    }

    @Test
    @DisplayName("Checkpoint 12.2: End-User Login, Profile Fetch, and Scoped Owned Accounts (/api/accounts/my)")
    void testUserLoginAndMyAccountsScope() throws Exception {
        LoginRequest login = new LoginRequest("rahul_sharma", "User@123");

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token", notNullValue()))
                .andExpect(jsonPath("$.role", is("ROLE_USER")))
                .andReturn();

        JsonNode loginJson = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String jwt = loginJson.get("token").asText();

        mockMvc.perform(get("/api/auth/me")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("rahul_sharma")))
                .andExpect(jsonPath("$.customerId", is("CUST101")));

        // /api/accounts/my should return only CUST101's accounts (ACC1001, ACC1002)
        mockMvc.perform(get("/api/accounts/my")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(greaterThanOrEqualTo(2))))
                .andExpect(jsonPath("$[*].customerId", everyItem(is("CUST101"))));
    }

    @Test
    @DisplayName("Checkpoint 12.3: New Customer Registration Provisions Live Bank Account & Grants Portal Access")
    void testRegistrationProvisionsAccountAndPortalAccess() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        RegisterUserRequest registerReq = new RegisterUserRequest(
                "portal_user_" + suffix,
                "portal_" + suffix + "@example.com",
                "Secret@123",
                "Portal",
                "Tester",
                "+91-9988776655",
                new BigDecimal("4500.00")
        );

        MvcResult regResult = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token", notNullValue()))
                .andExpect(jsonPath("$.balance", is(4500.00)))
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regResult.getResponse().getContentAsString());
        String jwt = regJson.get("token").asText();

        MvcResult myAccRes = mockMvc.perform(get("/api/accounts/my")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].balance", is(4500.0)))
                .andReturn();

        JsonNode accounts = objectMapper.readTree(myAccRes.getResponse().getContentAsString());
        String provisionedAccountId = accounts.get(0).get("accountId").asText();

        // Execute a UI-style Deposit directly from the newly registered portal account
        TransactionRequest depositReq = new TransactionRequest(
                "PORTAL-DEP-" + suffix,
                null,
                provisionedAccountId,
                new BigDecimal("500.00"),
                TransactionType.DEPOSIT
        );

        mockMvc.perform(post("/api/transactions")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(depositReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingDestinationBalance", is(5000.0)));
    }

    @Test
    @DisplayName("Checkpoint 12.4: UI Transfer Execution & Unified Transaction History Status Badges (SUCCESS / REJECTED)")
    void testTransferAndUnifiedTransactionHistoryStatusBadges() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        RegisterUserRequest registerReq = new RegisterUserRequest(
                "hist_user_" + suffix,
                "hist_" + suffix + "@example.com",
                "Secret@123",
                "History",
                "User",
                "+91-9123456789",
                new BigDecimal("2000.00")
        );

        MvcResult regResult = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerReq)))
                .andExpect(status().isCreated())
                .andReturn();

        String jwt = objectMapper.readTree(regResult.getResponse().getContentAsString()).get("token").asText();
        String sourceAccId = objectMapper.readTree(
                mockMvc.perform(get("/api/accounts/my").header("Authorization", "Bearer " + jwt))
                        .andReturn().getResponse().getContentAsString()
        ).get(0).get("accountId").asText();

        // 1. Valid transfer (₹500 to ACC2004) -> SUCCESS
        String successTxnId = "UI-TRN-OK-" + suffix;
        TransactionRequest validTransfer = new TransactionRequest(
                successTxnId, sourceAccId, "ACC2004", new BigDecimal("500.00"), TransactionType.TRANSFER
        );
        mockMvc.perform(post("/api/transactions")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validTransfer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("SUCCESS")))
                .andExpect(jsonPath("$.remainingSourceBalance", is(1500.0)));

        // 2. Overdraft transfer attempt (₹9000 from ₹1500) -> 400 Bad Request / REJECTED in history
        String rejectedTxnId = "UI-TRN-REJ-" + suffix;
        TransactionRequest overdraftTransfer = new TransactionRequest(
                rejectedTxnId, sourceAccId, "ACC2004", new BigDecimal("9000.00"), TransactionType.TRANSFER
        );
        mockMvc.perform(post("/api/transactions")
                        .header("Authorization", "Bearer " + jwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overdraftTransfer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode", is("ERR_INSUFFICIENT_FUNDS")));

        // 3. Query /api/transactions/history and confirm both SUCCESS and REJECTED badges appear
        MvcResult historyRes = mockMvc.perform(get("/api/transactions/history?limit=50")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isOk())
                .andReturn();

        String historyBody = historyRes.getResponse().getContentAsString();
        JsonNode historyList = objectMapper.readTree(historyBody);

        boolean foundSuccess = false;
        boolean foundRejected = false;
        for (JsonNode item : historyList) {
            String tid = item.get("transactionId").asText();
            String st = item.get("status").asText();
            if (successTxnId.equals(tid) && "SUCCESS".equals(st)) {
                foundSuccess = true;
            }
            if (rejectedTxnId.equals(tid) && "REJECTED".equals(st)) {
                foundRejected = true;
            }
        }
        assertThat(foundSuccess).isTrue();
        assertThat(foundRejected).isTrue();
    }
}
