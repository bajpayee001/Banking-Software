package com.bank.transaction.service;

import com.bank.transaction.dto.ConcurrencyTestResult;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.model.Account;
import com.bank.transaction.model.TransactionType;
import com.bank.transaction.repository.AccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

@Service
public class ConcurrencyEngine {

    private static final Logger log = LoggerFactory.getLogger(ConcurrencyEngine.class);

    private final TransactionService transactionService;
    private final AccountRepository accountRepository;
    private final ExecutorService transactionExecutor;

    public ConcurrencyEngine(TransactionService transactionService,
                             AccountRepository accountRepository,
                             @Qualifier("transactionExecutor") ExecutorService transactionExecutor) {
        this.transactionService = transactionService;
        this.accountRepository = accountRepository;
        this.transactionExecutor = transactionExecutor;
    }

    /**
     * Executes the mandatory concurrency invariant scenario:
     * - Account ACC1001 initialized with ₹10,000
     * - Thread A requests withdrawal of ₹7,000
     * - Thread B requests withdrawal of ₹5,000
     * - A CountDownLatch releases both threads simultaneously.
     * - Invariant: Exactly ONE transaction succeeds, the other fails with InsufficientBalanceException.
     * - Final balance is strictly non-negative (either ₹3,000 or ₹5,000, never negative!).
     */
    public ConcurrencyTestResult runMandatoryConcurrencyScenario() throws InterruptedException {
        String testAccountId = "ACC1001";

        // Reset account balance to exactly ₹10,000.00 for consistent reproducible test
        Account account = accountRepository.findById(testAccountId)
                .orElseThrow(() -> new RuntimeException("Account " + testAccountId + " not found"));
        account.setBalance(new BigDecimal("10000.00"));
        accountRepository.saveAndFlush(account);

        BigDecimal openingBalance = new BigDecimal("10000.00");
        String txnAId = "TXN-CONC-A-" + UUID.randomUUID().toString().substring(0, 8);
        String txnBId = "TXN-CONC-B-" + UUID.randomUUID().toString().substring(0, 8);

        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<ConcurrencyTestResult.ThreadExecutionDetail> executionDetails =
                Collections.synchronizedList(new ArrayList<>());

        // Thread A task: Withdraw 7,000
        Callable<Void> taskA = () -> {
            readyLatch.countDown();
            startLatch.await();
            long start = System.currentTimeMillis();
            try {
                TransactionRequest req = new TransactionRequest(
                        txnAId, testAccountId, null, new BigDecimal("7000.00"), TransactionType.WITHDRAWAL
                );
                TransactionResponse resp = transactionService.processTransaction(req);
                long duration = System.currentTimeMillis() - start;
                executionDetails.add(new ConcurrencyTestResult.ThreadExecutionDetail(
                        Thread.currentThread().getName(), txnAId, req.getAmount(), "SUCCESS",
                        "Withdrawal approved. Remaining balance: " + resp.remainingSourceBalance(), duration
                ));
            } catch (Exception ex) {
                long duration = System.currentTimeMillis() - start;
                executionDetails.add(new ConcurrencyTestResult.ThreadExecutionDetail(
                        Thread.currentThread().getName(), txnAId, new BigDecimal("7000.00"), "REJECTED/FAILED",
                        ex.getMessage(), duration
                ));
            }
            return null;
        };

        // Thread B task: Withdraw 5,000
        Callable<Void> taskB = () -> {
            readyLatch.countDown();
            startLatch.await();
            long start = System.currentTimeMillis();
            try {
                TransactionRequest req = new TransactionRequest(
                        txnBId, testAccountId, null, new BigDecimal("5000.00"), TransactionType.WITHDRAWAL
                );
                TransactionResponse resp = transactionService.processTransaction(req);
                long duration = System.currentTimeMillis() - start;
                executionDetails.add(new ConcurrencyTestResult.ThreadExecutionDetail(
                        Thread.currentThread().getName(), txnBId, req.getAmount(), "SUCCESS",
                        "Withdrawal approved. Remaining balance: " + resp.remainingSourceBalance(), duration
                ));
            } catch (Exception ex) {
                long duration = System.currentTimeMillis() - start;
                executionDetails.add(new ConcurrencyTestResult.ThreadExecutionDetail(
                        Thread.currentThread().getName(), txnBId, new BigDecimal("5000.00"), "REJECTED/FAILED",
                        ex.getMessage(), duration
                ));
            }
            return null;
        };

        Future<Void> futureA = transactionExecutor.submit(taskA);
        Future<Void> futureB = transactionExecutor.submit(taskB);

        // Wait until both worker threads are ready, then fire simultaneously
        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        try {
            futureA.get(10, TimeUnit.SECONDS);
            futureB.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            log.error("Error awaiting concurrency execution: {}", e.getMessage());
        }

        // Verify final state
        Account updatedAccount = accountRepository.findById(testAccountId).orElseThrow();
        BigDecimal finalBalance = updatedAccount.getBalance();

        long successCount = executionDetails.stream().filter(d -> "SUCCESS".equals(d.status())).count();
        boolean invariantSatisfied = (successCount == 1) && (finalBalance.compareTo(BigDecimal.ZERO) >= 0);

        String summary = invariantSatisfied
                ? "INVARIANT PROVEN: Opening balance ₹10,000 with concurrent requests ₹7,000 and ₹5,000 resulted in exactly ONE success and ONE rejection. Final balance is ₹" + finalBalance + " (>= 0)."
                : "INVARIANT VIOLATION DETECTED: Success count=" + successCount + ", Final balance=₹" + finalBalance;

        log.info("[CONCURRENCY-TEST-RESULT] {}", summary);

        return new ConcurrencyTestResult(
                testAccountId,
                openingBalance,
                finalBalance,
                invariantSatisfied,
                summary,
                executionDetails
        );
    }

    /**
     * Executes simultaneous bidirectional transfers (ACC1001 <-> ACC2004) to demonstrate
     * deterministic lock ordering (min(acc1, acc2) -> max(acc1, acc2)) with zero deadlocks
     * and exact conservation of total system liquidity.
     */
    public Map<String, Object> runBidirectionalDeadlockProbe(int transferPairs) throws InterruptedException {
        int pairs = Math.max(2, Math.min(transferPairs, 25));
        int totalTransfers = pairs * 2;
        String accA = "ACC1001";
        String accB = "ACC2004";

        Account accountA = accountRepository.findById(accA).orElseThrow();
        Account accountB = accountRepository.findById(accB).orElseThrow();
        BigDecimal combinedBefore = accountA.getBalance().add(accountB.getBalance());

        CountDownLatch readyLatch = new CountDownLatch(totalTransfers);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalTransfers);

        java.util.concurrent.atomic.AtomicInteger successes = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicInteger failures = new java.util.concurrent.atomic.AtomicInteger(0);
        long startMs = System.currentTimeMillis();

        for (int i = 0; i < totalTransfers; i++) {
            final boolean forward = (i % 2 == 0);
            final String txId = "PROBE-" + (forward ? "AB" : "BA") + "-" + i + "-" + UUID.randomUUID().toString().substring(0, 6);
            transactionExecutor.submit(() -> {
                try {
                    readyLatch.countDown();
                    startLatch.await();
                    String src = forward ? accA : accB;
                    String dest = forward ? accB : accA;
                    transactionService.processTransaction(
                            new TransactionRequest(txId, src, dest, new BigDecimal("25.00"), TransactionType.TRANSFER)
                    );
                    successes.incrementAndGet();
                } catch (Exception ex) {
                    failures.incrementAndGet();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        boolean completedWithoutTimeout = doneLatch.await(15, TimeUnit.SECONDS);
        long durationMs = Math.max(1, System.currentTimeMillis() - startMs);

        BigDecimal combinedAfter = accountRepository.findById(accA).orElseThrow().getBalance()
                .add(accountRepository.findById(accB).orElseThrow().getBalance());
        boolean balanceConserved = combinedBefore.compareTo(combinedAfter) == 0;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountPair", accA + " <-> " + accB);
        result.put("totalTransfers", totalTransfers);
        result.put("successfulTransfers", successes.get());
        result.put("failedTransfers", failures.get());
        result.put("deadlocksDetected", completedWithoutTimeout ? 0 : -1);
        result.put("balanceConserved", balanceConserved);
        result.put("combinedBalanceBefore", combinedBefore);
        result.put("combinedBalanceAfter", combinedAfter);
        result.put("durationMs", durationMs);
        result.put("summary", (completedWithoutTimeout && balanceConserved)
                ? "ZERO DEADLOCKS: All " + totalTransfers + " concurrent reciprocal transfers settled deterministically with conserved combined balance ₹" + combinedAfter + "."
                : "Probe completed with discrepancies.");
        return result;
    }
}
