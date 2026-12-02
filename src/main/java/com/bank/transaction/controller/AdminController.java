package com.bank.transaction.controller;

import com.bank.transaction.dto.AiQueryOptimizationReport;
import com.bank.transaction.model.Account;
import com.bank.transaction.model.AccountStatus;
import com.bank.transaction.model.FailedTransaction;
import com.bank.transaction.model.TransactionAudit;
import com.bank.transaction.model.TransactionStatus;
import com.bank.transaction.repository.AccountRepository;
import com.bank.transaction.repository.CustomerRepository;
import com.bank.transaction.repository.FailedTransactionRepository;
import com.bank.transaction.repository.TransactionAuditRepository;
import com.bank.transaction.repository.TransactionRepository;
import com.bank.transaction.repository.UserRepository;
import com.bank.transaction.service.ai.AiSqlOptimizerService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
@CrossOrigin(origins = "*")
public class AdminController {

    private final UserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionAuditRepository auditRepository;
    private final FailedTransactionRepository failedRepository;
    private final AiSqlOptimizerService aiSqlOptimizerService;

    public AdminController(UserRepository userRepository,
                           CustomerRepository customerRepository,
                           AccountRepository accountRepository,
                           TransactionRepository transactionRepository,
                           TransactionAuditRepository auditRepository,
                           FailedTransactionRepository failedRepository,
                           AiSqlOptimizerService aiSqlOptimizerService) {
        this.userRepository = userRepository;
        this.customerRepository = customerRepository;
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.auditRepository = auditRepository;
        this.failedRepository = failedRepository;
        this.aiSqlOptimizerService = aiSqlOptimizerService;
    }

    /**
     * Admin-only: Returns comprehensive system-wide volume, liquidity, health, and latency metrics.
     */
    @GetMapping("/system-summary")
    public ResponseEntity<Map<String, Object>> getSystemSummary() {
        long successTxns = transactionRepository.countByStatus(TransactionStatus.SUCCESS);
        long totalFailed = failedRepository.count();
        long totalAttempted = successTxns + totalFailed;
        double successRate = totalAttempted == 0
                ? 100.0
                : Math.round(((double) successTxns / totalAttempted) * 10000.0) / 100.0;

        BigDecimal totalLiquidity = accountRepository.sumAllBalances();
        BigDecimal totalVolume = transactionRepository.sumAmountByStatus(TransactionStatus.SUCCESS);

        List<TransactionAudit> recentAudits = auditRepository.findRecent(PageRequest.of(0, 50));
        double avgDurationMs = recentAudits.stream()
                .mapToLong(TransactionAudit::getDurationMs)
                .average()
                .orElse(0.0);

        Map<String, Object> summary = new HashMap<>();
        summary.put("totalUsers", userRepository.count());
        summary.put("totalCustomers", customerRepository.count());
        summary.put("totalAccounts", accountRepository.count());
        summary.put("activeAccounts", accountRepository.countByStatus(AccountStatus.ACTIVE));
        summary.put("frozenAccounts", accountRepository.countByStatus(AccountStatus.FROZEN));
        summary.put("closedAccounts", accountRepository.countByStatus(AccountStatus.CLOSED));
        summary.put("totalTransactions", transactionRepository.count());
        summary.put("totalAuditRecords", auditRepository.count());
        summary.put("totalFailedTransactions", totalFailed);
        summary.put("totalSystemLiquidity", totalLiquidity != null ? totalLiquidity : BigDecimal.ZERO);
        summary.put("totalVolumeProcessed", totalVolume != null ? totalVolume : BigDecimal.ZERO);
        summary.put("successRatePercent", successRate);
        summary.put("avgDurationMs", Math.round(avgDurationMs * 100.0) / 100.0);
        summary.put("systemStatus", "OPERATIONAL");
        return ResponseEntity.ok(summary);
    }

    /**
     * Admin-only: Returns combined live audit stream, recent failures, and failure category breakdown.
     */
    @GetMapping("/audit-stream")
    public ResponseEntity<Map<String, Object>> getAuditStream(@RequestParam(defaultValue = "25") int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 100));
        List<TransactionAudit> audits = auditRepository.findRecent(PageRequest.of(0, boundedLimit));
        List<FailedTransaction> failures = failedRepository.findRecent(PageRequest.of(0, boundedLimit));

        Map<String, Long> failureBreakdown = failedRepository.findAll().stream()
                .collect(Collectors.groupingBy(FailedTransaction::getErrorCategory, Collectors.counting()));

        Map<String, Object> payload = new HashMap<>();
        payload.put("audits", audits);
        payload.put("failures", failures);
        payload.put("failureBreakdown", failureBreakdown);
        return ResponseEntity.ok(payload);
    }

    /**
     * Admin-only: Aggregates AI SQL Optimizer and anomaly health insights for Admin Dashboard.
     */
    @GetMapping("/ai-insights")
    public ResponseEntity<AiQueryOptimizationReport> getAdminAiInsights() {
        return ResponseEntity.ok(aiSqlOptimizerService.diagnoseAllQueries());
    }

    /**
     * Admin-only: Freeze an account.
     */
    @PostMapping("/accounts/{accountId}/freeze")
    public ResponseEntity<Map<String, Object>> freezeAccount(@PathVariable String accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        account.setStatus(AccountStatus.FROZEN);
        account.setUpdatedAt(LocalDateTime.now());
        accountRepository.save(account);

        Map<String, Object> response = new HashMap<>();
        response.put("accountId", accountId);
        response.put("status", "FROZEN");
        response.put("message", "Account successfully frozen by administrator");
        return ResponseEntity.ok(response);
    }

    /**
     * Admin-only: Unfreeze / reactivate an account.
     */
    @PostMapping("/accounts/{accountId}/unfreeze")
    public ResponseEntity<Map<String, Object>> unfreezeAccount(@PathVariable String accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        account.setStatus(AccountStatus.ACTIVE);
        account.setUpdatedAt(LocalDateTime.now());
        accountRepository.save(account);

        Map<String, Object> response = new HashMap<>();
        response.put("accountId", accountId);
        response.put("status", "ACTIVE");
        response.put("message", "Account successfully reactivated by administrator");
        return ResponseEntity.ok(response);
    }
}
