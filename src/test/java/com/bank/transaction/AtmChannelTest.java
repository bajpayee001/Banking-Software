package com.bank.transaction;

import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.atm.*;
import com.bank.transaction.dto.auth.LoginRequest;
import com.bank.transaction.exception.*;
import com.bank.transaction.logging.PiiDataSanitizer;
import com.bank.transaction.model.*;
import com.bank.transaction.repository.*;
import com.bank.transaction.service.AtmService;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class AtmChannelTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AtmService atmService;

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AtmCardRepository atmCardRepository;

    @Autowired
    private AtmTerminalRepository atmTerminalRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private PiiDataSanitizer piiDataSanitizer;

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, password))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
        return node.get("token").asText();
    }

    @Test
    @DisplayName("ATM 1: End-to-End Withdrawal, Note Breakdown, Terminal Cash Update, Deposit, Balance & PII Masking")
    void testAtmWithdrawalDepositBalanceAndPiiSanitization() throws Exception {
        String userToken = loginAndGetToken("rahul_sharma", "User@123");

        // 1. Verify UI includes ATM workspace
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"tab-atm\"")))
                .andExpect(content().string(containsString("atm-terminal-select")));

        // 2. Verify scoped card listing excludes Priya's cards
        mockMvc.perform(get("/api/atm/cards")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].cardId", hasItems("CARD-1001", "CARD-1002")))
                .andExpect(jsonPath("$[*].cardId", not(hasItem("CARD-2001"))));

        // 3. Valid ATM withdrawal of ₹3,800 from ACC1002 (50,000 -> 46,200) via ATM-DEL-01 (500,000 -> 496,200)
        String withdrawTxId = "ATM-WTH-" + UUID.randomUUID().toString().substring(0, 8);
        AtmWithdrawRequest withdrawReq = new AtmWithdrawRequest(
                withdrawTxId, "4532-8910-4421-1002", "1234", new BigDecimal("3800.00"), "ATM-DEL-01");

        mockMvc.perform(post("/api/atm/withdraw")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(withdrawReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value(withdrawTxId))
                .andExpect(jsonPath("$.channel").value("ATM"))
                .andExpect(jsonPath("$.terminalId").value("ATM-DEL-01"))
                .andExpect(jsonPath("$.remainingBalance").value(46200.00))
                .andExpect(jsonPath("$.remainingDailyLimit").value(36200.00))
                .andExpect(jsonPath("$.noteBreakdown.500").value(7))
                .andExpect(jsonPath("$.noteBreakdown.200").value(1))
                .andExpect(jsonPath("$.noteBreakdown.100").value(1));

        Transaction persisted = transactionRepository.findById(withdrawTxId).orElseThrow();
        assertThat(persisted.getChannel()).isEqualTo(TransactionChannel.ATM);
        assertThat(persisted.getTerminalId()).isEqualTo("ATM-DEL-01");
        assertThat(atmTerminalRepository.findById("ATM-DEL-01").orElseThrow().getCashAvailable())
                .isEqualByComparingTo("496200.00");

        // 4. Valid ATM deposit of ₹1,500 on ACC1002 (46,200 -> 47,700) & ATM-DEL-01 (496,200 -> 497,700)
        String depositTxId = "ATM-DEP-" + UUID.randomUUID().toString().substring(0, 8);
        AtmDepositRequest depositReq = new AtmDepositRequest(
                depositTxId, "4532-8910-4421-1002", "1234", new BigDecimal("1500.00"), "ATM-DEL-01");

        mockMvc.perform(post("/api/atm/deposit")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(depositReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingBalance").value(47700.00));

        assertThat(atmTerminalRepository.findById("ATM-DEL-01").orElseThrow().getCashAvailable())
                .isEqualByComparingTo("497700.00");

        // 5. PIN-verified balance inquiry reflects remaining daily limit cleanly
        AtmBalanceRequest balReq = new AtmBalanceRequest("4532-8910-4421-1002", "1234", "ATM-DEL-01");
        mockMvc.perform(post("/api/atm/balance-inquiry")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(balReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingBalance").value(47700.00))
                .andExpect(jsonPath("$.remainingDailyLimit").value(36200.00));

        // 6. Verify PII sanitizer masks card PAN and ATM PIN values
        String sanitized = piiDataSanitizer.sanitize("card=4532-8910-4421-1002 pin=1234 newPin=4321");
        assertThat(sanitized).doesNotContain("4532-8910-4421-1002");
        assertThat(sanitized).doesNotContain("1234");
        assertThat(sanitized).doesNotContain("4321");
    }

    @Test
    @DisplayName("ATM 2: Reject Invalid ₹100 Denomination, Per-Txn Cap (>₹20k), and Out-Of-Cash Terminal")
    void testDenominationPerTxnLimitAndTerminalOutOfCash() throws Exception {
        String userToken = loginAndGetToken("priya_patel", "User@123");
        String adminToken = loginAndGetToken("admin", "Admin@123");

        // 1. Non-₹100 multiple (₹150) rejected cleanly
        AtmWithdrawRequest badDenom = new AtmWithdrawRequest(
                "ATM-BAD-DENOM-" + UUID.randomUUID().toString().substring(0, 6),
                "4532-8910-4421-2001", "1234", new BigDecimal("150.00"), "ATM-MUM-02");
        mockMvc.perform(post("/api/atm/withdraw")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badDenom)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("ERR_ATM_LIMIT_EXCEEDED"));

        // 2. Exceeds per-transaction limit (₹25,000 > ₹20,000)
        AtmWithdrawRequest overPerTxn = new AtmWithdrawRequest(
                "ATM-OVER-TXN-" + UUID.randomUUID().toString().substring(0, 6),
                "4532-8910-4421-2001", "1234", new BigDecimal("25000.00"), "ATM-MUM-02");
        mockMvc.perform(post("/api/atm/withdraw")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(overPerTxn)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("ERR_ATM_LIMIT_EXCEEDED"));

        // 3. Lower ATM-MUM-02 cash reserve to ₹500 -> ₹1,000 withdrawal fails with 503 ERR_ATM_OUT_OF_CASH
        AtmTerminal mumTerminal = atmTerminalRepository.findById("ATM-MUM-02").orElseThrow();
        mumTerminal.setCashAvailable(new BigDecimal("500.00"));
        atmTerminalRepository.saveAndFlush(mumTerminal);

        BigDecimal balanceBefore = accountRepository.findById("ACC2001").orElseThrow().getBalance();
        AtmWithdrawRequest terminalEmpty = new AtmWithdrawRequest(
                "ATM-NO-CASH-" + UUID.randomUUID().toString().substring(0, 6),
                "4532-8910-4421-2001", "1234", new BigDecimal("1000.00"), "ATM-MUM-02");

        mockMvc.perform(post("/api/atm/withdraw")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(terminalEmpty)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("ERR_ATM_OUT_OF_CASH"));

        assertThat(accountRepository.findById("ACC2001").orElseThrow().getBalance())
                .isEqualByComparingTo(balanceBefore);

        // 4. Admin refills ATM-MUM-02 cash reserve cleanly
        mockMvc.perform(post("/api/admin/atm/terminals/ATM-MUM-02/refill")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("amount", 50000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashAvailable").value(50500.00))
                .andExpect(jsonPath("$.status").value("ONLINE"));
    }

    @Test
    @DisplayName("ATM 3: 3-Strike Wrong PIN Card Lockout, RBAC Admin Unblock, and PIN Change")
    void testThreeStrikePinLockoutAdminUnblockAndPinChange() throws Exception {
        String userToken = loginAndGetToken("rahul_sharma", "User@123");
        String adminToken = loginAndGetToken("admin", "Admin@123");

        // Attempt 1 & 2 with wrong PIN -> 401 Unauthorized
        for (int attempt = 1; attempt <= 2; attempt++) {
            AtmBalanceRequest badPin = new AtmBalanceRequest("4532-8910-4421-1001", "9999", "ATM-DEL-01");
            mockMvc.perform(post("/api/atm/balance-inquiry")
                            .header("Authorization", "Bearer " + userToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badPin)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("ERR_ATM_INVALID_PIN"));
        }

        // Attempt 3 with wrong PIN -> 403 Forbidden & permanent card BLOCKED
        AtmBalanceRequest thirdBadPin = new AtmBalanceRequest("4532-8910-4421-1001", "9999", "ATM-DEL-01");
        mockMvc.perform(post("/api/atm/balance-inquiry")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(thirdBadPin)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ERR_ATM_CARD_BLOCKED"));

        AtmCard blockedCard = atmCardRepository.findById("CARD-1001").orElseThrow();
        assertThat(blockedCard.getStatus()).isEqualTo(AtmCardStatus.BLOCKED);
        assertThat(blockedCard.getFailedPinAttempts()).isEqualTo(3);

        // Even with CORRECT PIN, blocked card must remain rejected
        AtmBalanceRequest validPinOnBlocked = new AtmBalanceRequest("4532-8910-4421-1001", "1234", "ATM-DEL-01");
        mockMvc.perform(post("/api/atm/balance-inquiry")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validPinOnBlocked)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ERR_ATM_CARD_BLOCKED"));

        // RBAC check: regular user cannot unblock card
        mockMvc.perform(post("/api/admin/atm/cards/CARD-1001/unblock")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());

        // Admin unblocks card -> ACTIVE & 0 failed attempts
        mockMvc.perform(post("/api/admin/atm/cards/CARD-1001/unblock")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Change PIN from 1234 -> 4321
        AtmPinChangeRequest pinChangeReq = new AtmPinChangeRequest("4532-8910-4421-1001", "1234", "4321");
        mockMvc.perform(post("/api/atm/pin-change")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(pinChangeReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        // Old PIN 1234 fails; new PIN 4321 succeeds
        mockMvc.perform(post("/api/atm/balance-inquiry")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AtmBalanceRequest("4532-8910-4421-1001", "1234", "ATM-DEL-01"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/atm/balance-inquiry")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new AtmBalanceRequest("4532-8910-4421-1001", "4321", "ATM-DEL-01"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingBalance").value(10000.00));
    }

    @Test
    @DisplayName("ATM 4: Concurrent Daily-Limit Race Protection Under Simultaneous Requests")
    void testConcurrentAtmDailyLimitCannotBeBypassed() throws InterruptedException {
        // ACC2001 starts at ₹100,000. CARD-2001 has daily limit ₹40,000.
        // Step 1: Withdraw ₹20,000 (₹20,000 remaining in daily cap).
        atmService.withdraw(new AtmWithdrawRequest(
                "ATM-DL-INIT-" + UUID.randomUUID().toString().substring(0, 6),
                "4532-8910-4421-2001", "1234", new BigDecimal("20000.00"), "ATM-DEL-01"));

        // Step 2: Fire 4 simultaneous ₹15,000 withdrawals (total requested ₹60,000 against ₹20,000 left)
        int concurrent = 4;
        ExecutorService executor = Executors.newFixedThreadPool(concurrent);
        CountDownLatch ready = new CountDownLatch(concurrent);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(concurrent);

        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger limitRejects = new AtomicInteger(0);
        AtomicInteger otherErrors = new AtomicInteger(0);

        for (int i = 0; i < concurrent; i++) {
            final String txId = "ATM-DL-RACE-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    atmService.withdraw(new AtmWithdrawRequest(
                            txId, "4532-8910-4421-2001", "1234", new BigDecimal("15000.00"), "ATM-DEL-01"));
                    successes.incrementAndGet();
                } catch (AtmLimitExceededException ex) {
                    limitRejects.incrementAndGet();
                } catch (Exception ex) {
                    otherErrors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        executor.shutdownNow();

        assertThat(otherErrors.get()).isZero();
        assertThat(successes.get()).isEqualTo(1);
        assertThat(limitRejects.get()).isEqualTo(3);

        // Total withdrawn today = 20,000 + 15,000 = 35,000 -> ACC2001 balance = 65,000.00
        assertThat(accountRepository.findById("ACC2001").orElseThrow().getBalance())
                .isEqualByComparingTo("65000.00");
    }

    @Test
    @DisplayName("ATM 5: Cross-Channel ATM vs Internet Banking Contention & ATM Idempotency")
    void testCrossChannelRaceAndAtmIdempotency() throws InterruptedException {
        // Part A: Cross-channel race on ACC1001 (balance = ₹10,000.00)
        // Thread 1 fires ATM ₹7,000 withdrawal; Thread 2 simultaneously fires Web ₹5,000 transfer ACC1001 -> ACC2004
        BigDecimal acc2004Before = accountRepository.findById("ACC2004").orElseThrow().getBalance();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);

        AtomicInteger atmWins = new AtomicInteger(0);
        AtomicInteger webWins = new AtomicInteger(0);
        AtomicInteger insufficientCount = new AtomicInteger(0);
        AtomicInteger otherErrors = new AtomicInteger(0);

        executor.submit(() -> {
            ready.countDown();
            try {
                start.await();
                atmService.withdraw(new AtmWithdrawRequest(
                        "XCH-ATM-" + UUID.randomUUID().toString().substring(0, 6),
                        "4532-8910-4421-1001", "1234", new BigDecimal("7000.00"), "ATM-DEL-01"));
                atmWins.incrementAndGet();
            } catch (InsufficientBalanceException ibe) {
                insufficientCount.incrementAndGet();
            } catch (Exception ex) {
                otherErrors.incrementAndGet();
            } finally {
                done.countDown();
            }
        });

        executor.submit(() -> {
            ready.countDown();
            try {
                start.await();
                transactionService.processTransaction(new TransactionRequest(
                        "XCH-WEB-" + UUID.randomUUID().toString().substring(0, 6),
                        "ACC1001", "ACC2004", new BigDecimal("5000.00"),
                        TransactionType.TRANSFER, TransactionChannel.INTERNET_BANKING, null));
                webWins.incrementAndGet();
            } catch (InsufficientBalanceException ibe) {
                insufficientCount.incrementAndGet();
            } catch (Exception ex) {
                otherErrors.incrementAndGet();
            } finally {
                done.countDown();
            }
        });

        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        start.countDown();
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        executor.shutdownNow();

        assertThat(otherErrors.get()).isZero();
        assertThat(atmWins.get() + webWins.get()).isEqualTo(1);
        assertThat(insufficientCount.get()).isEqualTo(1);

        BigDecimal acc1001After = accountRepository.findById("ACC1001").orElseThrow().getBalance();
        BigDecimal acc2004After = accountRepository.findById("ACC2004").orElseThrow().getBalance();
        if (atmWins.get() == 1) {
            assertThat(acc1001After).isEqualByComparingTo("3000.00");
            assertThat(acc2004After).isEqualByComparingTo(acc2004Before);
        } else {
            assertThat(acc1001After).isEqualByComparingTo("5000.00");
            assertThat(acc2004After).isEqualByComparingTo(acc2004Before.add(new BigDecimal("5000.00")));
        }

        // Part B: Simultaneous Duplicate ATM Transaction ID only dispenses once
        BigDecimal acc1002Before = accountRepository.findById("ACC1002").orElseThrow().getBalance();
        BigDecimal terminalBefore = atmTerminalRepository.findById("ATM-DEL-01").orElseThrow().getCashAvailable();
        String sharedAtmTxId = "ATM-IDEMP-" + UUID.randomUUID().toString().substring(0, 8);

        ExecutorService dupExec = Executors.newFixedThreadPool(2);
        CountDownLatch dupReady = new CountDownLatch(2);
        CountDownLatch dupStart = new CountDownLatch(1);
        CountDownLatch dupDone = new CountDownLatch(2);
        AtomicInteger dupSucc = new AtomicInteger(0);
        AtomicInteger dupRej = new AtomicInteger(0);

        for (int i = 0; i < 2; i++) {
            dupExec.submit(() -> {
                dupReady.countDown();
                try {
                    dupStart.await();
                    atmService.withdraw(new AtmWithdrawRequest(
                            sharedAtmTxId, "4532-8910-4421-1002", "1234", new BigDecimal("1000.00"), "ATM-DEL-01"));
                    dupSucc.incrementAndGet();
                } catch (DuplicateTransactionException dup) {
                    dupRej.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    dupDone.countDown();
                }
            });
        }

        assertThat(dupReady.await(10, TimeUnit.SECONDS)).isTrue();
        dupStart.countDown();
        assertThat(dupDone.await(20, TimeUnit.SECONDS)).isTrue();
        dupExec.shutdownNow();

        assertThat(dupSucc.get()).isEqualTo(1);
        assertThat(dupRej.get()).isEqualTo(1);
        assertThat(accountRepository.findById("ACC1002").orElseThrow().getBalance())
                .isEqualByComparingTo(acc1002Before.subtract(new BigDecimal("1000.00")));
        assertThat(atmTerminalRepository.findById("ATM-DEL-01").orElseThrow().getCashAvailable())
                .isEqualByComparingTo(terminalBefore.subtract(new BigDecimal("1000.00")));
    }
}
