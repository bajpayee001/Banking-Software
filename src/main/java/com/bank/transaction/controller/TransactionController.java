package com.bank.transaction.controller;

import com.bank.transaction.dto.TransactionHistoryItemDTO;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.model.FailedTransaction;
import com.bank.transaction.model.Transaction;
import com.bank.transaction.model.TransactionAudit;
import com.bank.transaction.model.User;
import com.bank.transaction.repository.FailedTransactionRepository;
import com.bank.transaction.repository.TransactionAuditRepository;
import com.bank.transaction.repository.TransactionRepository;
import com.bank.transaction.repository.UserRepository;
import com.bank.transaction.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/transactions")
@CrossOrigin(origins = "*")
public class TransactionController {

    private static final Set<String> REJECTION_CATEGORIES = Set.of(
            "VALIDATION_ERROR",
            "INSUFFICIENT_FUNDS",
            "ACCOUNT_INACTIVE",
            "ACCOUNT_NOT_FOUND",
            "DUPLICATE_TRANSACTION",
            "SECURITY_FRAUD_RISK",
            "BUSINESS_RULE_VIOLATION"
    );

    private final TransactionService transactionService;
    private final TransactionRepository transactionRepository;
    private final TransactionAuditRepository auditRepository;
    private final FailedTransactionRepository failedRepository;
    private final UserRepository userRepository;

    public TransactionController(TransactionService transactionService,
                                 TransactionRepository transactionRepository,
                                 TransactionAuditRepository auditRepository,
                                 FailedTransactionRepository failedRepository,
                                 UserRepository userRepository) {
        this.transactionService = transactionService;
        this.transactionRepository = transactionRepository;
        this.auditRepository = auditRepository;
        this.failedRepository = failedRepository;
        this.userRepository = userRepository;
    }

    @PostMapping
    public ResponseEntity<TransactionResponse> executeTransaction(@Valid @RequestBody TransactionRequest request) {
        TransactionResponse response = transactionService.processTransaction(request);
        return ResponseEntity.ok(response);
    }

    @GetMapping
    public ResponseEntity<List<Transaction>> getRecentTransactions(@RequestParam(defaultValue = "30") int limit) {
        return ResponseEntity.ok(transactionRepository.findTopRecent(PageRequest.of(0, limit)));
    }

    /**
     * Unified transaction ledger feed combining committed transactions and failed/rejected attempts
     * with standardized status badges (SUCCESS, FAILED, REJECTED).
     */
    @GetMapping("/history")
    public ResponseEntity<List<TransactionHistoryItemDTO>> getTransactionHistory(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(defaultValue = "40") int limit) {

        int boundedLimit = Math.max(1, Math.min(limit, 200));
        User currentUser = userDetails != null
                ? userRepository.findByUsername(userDetails.getUsername()).orElse(null)
                : null;

        List<Transaction> txns;
        if (currentUser != null && currentUser.getCustomer() != null) {
            txns = transactionRepository.findRecentByCustomer(
                    currentUser.getCustomer().getCustomerId(),
                    PageRequest.of(0, boundedLimit)
            );
        } else {
            txns = transactionRepository.findTopRecent(PageRequest.of(0, boundedLimit));
        }

        List<TransactionHistoryItemDTO> history = new ArrayList<>();
        for (Transaction t : txns) {
            String ch = t.getChannel() != null ? t.getChannel().name() : "INTERNET_BANKING";
            String txNote = t.getTerminalId() != null
                    ? "Transaction settled atomically (" + ch + " · " + t.getTerminalId() + ")"
                    : "Transaction settled atomically";
            history.add(new TransactionHistoryItemDTO(
                    t.getTransactionId(),
                    t.getType() != null ? t.getType().name() : "UNKNOWN",
                    t.getSourceAccount() != null ? t.getSourceAccount().getAccountId() : null,
                    t.getDestinationAccount() != null ? t.getDestinationAccount().getAccountId() : null,
                    t.getAmount(),
                    t.getStatus() != null ? t.getStatus().name() : "SUCCESS",
                    txNote,
                    t.getCreatedAt(),
                    ch
            ));
        }

        List<FailedTransaction> failures = failedRepository.findRecent(PageRequest.of(0, boundedLimit));
        for (FailedTransaction f : failures) {
            String badgeStatus = REJECTION_CATEGORIES.contains(f.getErrorCategory()) ? "REJECTED" : "FAILED";
            String failChannel = f.getErrorCode() != null && f.getErrorCode().startsWith("ERR_ATM_")
                    ? "ATM"
                    : "CORE";
            history.add(new TransactionHistoryItemDTO(
                    f.getTransactionId(),
                    f.getErrorCategory(),
                    null,
                    null,
                    null,
                    badgeStatus,
                    "[" + f.getErrorCode() + "] " + f.getFailureReason(),
                    f.getFailedAt(),
                    failChannel
            ));
        }

        history.sort(Comparator.comparing(
                TransactionHistoryItemDTO::timestamp,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));

        if (history.size() > boundedLimit) {
            history = history.subList(0, boundedLimit);
        }

        return ResponseEntity.ok(history);
    }

    @GetMapping("/audit")
    public ResponseEntity<List<TransactionAudit>> getRecentAudits(@RequestParam(defaultValue = "30") int limit) {
        return ResponseEntity.ok(auditRepository.findRecent(PageRequest.of(0, limit)));
    }

    @GetMapping("/failed")
    public ResponseEntity<List<FailedTransaction>> getRecentFailed(@RequestParam(defaultValue = "30") int limit) {
        return ResponseEntity.ok(failedRepository.findRecent(PageRequest.of(0, limit)));
    }
}
