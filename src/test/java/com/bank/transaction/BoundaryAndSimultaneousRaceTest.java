package com.bank.transaction;

import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.exception.AccountInactiveException;
import com.bank.transaction.exception.DuplicateTransactionException;
import com.bank.transaction.exception.InsufficientBalanceException;
import com.bank.transaction.exception.InvalidTransactionException;
import com.bank.transaction.model.Account;
import com.bank.transaction.model.TransactionType;
import com.bank.transaction.repository.AccountRepository;
import com.bank.transaction.service.TransactionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class BoundaryAndSimultaneousRaceTest {

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private AccountRepository accountRepository;

    @Test
    @DisplayName("Boundary 1: Zero, Negative, >2 Decimal Scale Rejections & Exact ₹0.01 Minimum Unit")
    void testNumericBoundariesAndMinimumUnit() {
        String uid = UUID.randomUUID().toString().substring(0, 6);

        // Zero amount
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-ZERO-" + uid, null, "ACC2004", new BigDecimal("0.00"), TransactionType.DEPOSIT)))
                .isInstanceOf(InvalidTransactionException.class);

        // Negative amount
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-NEG-" + uid, null, "ACC2004", new BigDecimal("-0.01"), TransactionType.DEPOSIT)))
                .isInstanceOf(InvalidTransactionException.class);

        // Sub-paise 3 decimal places precision overflow
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-DEC3-" + uid, null, "ACC2004", new BigDecimal("10.125"), TransactionType.DEPOSIT)))
                .isInstanceOf(InvalidTransactionException.class)
                .hasMessageContaining("exceed 2 decimal places");

        // Minimum valid boundary ₹0.01 must succeed cleanly
        BigDecimal before = accountRepository.findById("ACC2004").orElseThrow().getBalance();
        TransactionResponse minResp = transactionService.processTransaction(
                new TransactionRequest("BND-MIN-" + uid, null, "ACC2004", new BigDecimal("0.01"), TransactionType.DEPOSIT));
        assertThat(minResp.remainingDestinationBalance()).isEqualByComparingTo(before.add(new BigDecimal("0.01")));
    }

    @Test
    @DisplayName("Boundary 2: Exact Full-Balance Depletion to ₹0.00 (With Whitespace Normalization)")
    void testExactFullBalanceWithdrawalAndWhitespaceTrimming() {
        Account acc = accountRepository.findById("ACC1001").orElseThrow();
        acc.setBalance(new BigDecimal("5000.00"));
        accountRepository.saveAndFlush(acc);

        String uid = UUID.randomUUID().toString().substring(0, 6);

        // Exact ₹5,000.00 withdrawal with padded whitespace around ID & account ID -> balance drops to exact ₹0.00
        TransactionResponse resp = transactionService.processTransaction(
                new TransactionRequest(" BND-EXACT-" + uid + " ", " ACC1001 ", null, new BigDecimal("5000.00"), TransactionType.WITHDRAWAL));
        assertThat(resp.remainingSourceBalance()).isEqualByComparingTo("0.00");

        // Next ₹0.01 attempt must be rejected cleanly with balance remaining non-negative ₹0.00
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-OVER-" + uid, "ACC1001", null, new BigDecimal("0.01"), TransactionType.WITHDRAWAL)))
                .isInstanceOf(InsufficientBalanceException.class);

        assertThat(accountRepository.findById("ACC1001").orElseThrow().getBalance()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("Boundary 3: Closed Account (ACC6001) & Frozen Account (ACC3001) Rejection Across All Operations")
    void testClosedAndFrozenAccountBoundaries() {
        String uid = UUID.randomUUID().toString().substring(0, 6);

        // Closed account deposit
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-CLS-DEP-" + uid, null, "ACC6001", new BigDecimal("100.00"), TransactionType.DEPOSIT)))
                .isInstanceOf(AccountInactiveException.class);

        // Closed account transfer destination
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-CLS-TRN-" + uid, "ACC1001", "ACC6001", new BigDecimal("100.00"), TransactionType.TRANSFER)))
                .isInstanceOf(AccountInactiveException.class);

        // Frozen account withdrawal
        assertThatThrownBy(() -> transactionService.processTransaction(
                new TransactionRequest("BND-FRZ-WTH-" + uid, "ACC3001", null, new BigDecimal("100.00"), TransactionType.WITHDRAWAL)))
                .isInstanceOf(AccountInactiveException.class);
    }

    @Test
    @DisplayName("Simultaneous Stress 4: 10 Parallel Withdrawals of ₹2,000 Against ₹5,000 (Exactly 2 Win, 8 Fail)")
    void testTenWayOverdraftContentionBoundary() throws InterruptedException {
        Account acc = accountRepository.findById("ACC1001").orElseThrow();
        acc.setBalance(new BigDecimal("5000.00"));
        accountRepository.saveAndFlush(acc);

        int threads = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger insufficientRejections = new AtomicInteger(0);
        AtomicInteger otherErrors = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            final String txnId = "RACE10-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            executor.submit(() -> {
                try {
                    readyLatch.countDown();
                    startLatch.await();
                    transactionService.processTransaction(
                            new TransactionRequest(txnId, "ACC1001", null, new BigDecimal("2000.00"), TransactionType.WITHDRAWAL));
                    successes.incrementAndGet();
                } catch (InsufficientBalanceException ibe) {
                    insufficientRejections.incrementAndGet();
                } catch (Exception ex) {
                    otherErrors.incrementAndGet();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertThat(completed).isTrue();
        assertThat(otherErrors.get()).isEqualTo(0);
        assertThat(successes.get()).isEqualTo(2);
        assertThat(insufficientRejections.get()).isEqualTo(8);
        assertThat(accountRepository.findById("ACC1001").orElseThrow().getBalance()).isEqualByComparingTo("1000.00");
    }

    @Test
    @DisplayName("Simultaneous Stress 5: 4-Way Circular Deadlock Ring (40 Concurrent Transfers, 0 Deadlocks)")
    void testMultiAccountCircularDeadlockRing() throws InterruptedException {
        List<String> ring = List.of("ACC1001", "ACC1002", "ACC2001", "ACC2004");
        BigDecimal combinedBefore = ring.stream()
                .map(id -> accountRepository.findById(id).orElseThrow().getBalance())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        int totalTransfers = 40;
        ExecutorService executor = Executors.newFixedThreadPool(20);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalTransfers);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger failures = new AtomicInteger(0);

        for (int i = 0; i < totalTransfers; i++) {
            final String src = ring.get(i % ring.size());
            final String dest = ring.get((i + 1) % ring.size());
            final String txnId = "RING-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            executor.submit(() -> {
                try {
                    startLatch.await();
                    transactionService.processTransaction(
                            new TransactionRequest(txnId, src, dest, new BigDecimal("15.00"), TransactionType.TRANSFER));
                    successes.incrementAndGet();
                } catch (Exception ex) {
                    failures.incrementAndGet();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = doneLatch.await(20, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertThat(completed).isTrue();
        assertThat(successes.get()).isEqualTo(totalTransfers);
        assertThat(failures.get()).isEqualTo(0);

        BigDecimal combinedAfter = ring.stream()
                .map(id -> accountRepository.findById(id).orElseThrow().getBalance())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(combinedAfter).isEqualByComparingTo(combinedBefore);
    }

    @Test
    @DisplayName("Simultaneous Stress 6: Cross-Account Racing Duplicate Transaction ID Only Commits Once")
    void testCrossAccountDuplicateTxnIdRace() throws InterruptedException {
        String sharedTxnId = "CROSS-DUP-" + UUID.randomUUID().toString().substring(0, 8);
        BigDecimal acc1Before = accountRepository.findById("ACC1001").orElseThrow().getBalance();
        BigDecimal acc2Before = accountRepository.findById("ACC2004").orElseThrow().getBalance();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);

        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger duplicates = new AtomicInteger(0);

        // Thread 1 targets ACC1001, Thread 2 targets ACC2004 with identical transactionId
        for (String targetAcc : List.of("ACC1001", "ACC2004")) {
            executor.submit(() -> {
                try {
                    readyLatch.countDown();
                    startLatch.await();
                    transactionService.processTransaction(
                            new TransactionRequest(sharedTxnId, null, targetAcc, new BigDecimal("500.00"), TransactionType.DEPOSIT));
                    successes.incrementAndGet();
                } catch (DuplicateTransactionException dte) {
                    duplicates.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertThat(completed).isTrue();
        assertThat(successes.get()).isEqualTo(1);
        assertThat(duplicates.get()).isEqualTo(1);

        BigDecimal totalAdded = accountRepository.findById("ACC1001").orElseThrow().getBalance().subtract(acc1Before)
                .add(accountRepository.findById("ACC2004").orElseThrow().getBalance().subtract(acc2Before));
        assertThat(totalAdded).isEqualByComparingTo("500.00");
    }
}
