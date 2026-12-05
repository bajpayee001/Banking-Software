package com.bank.transaction.service;

import com.bank.transaction.dto.FraudAssessmentResult;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.exception.*;
import com.bank.transaction.model.*;
import com.bank.transaction.repository.AccountRepository;
import com.bank.transaction.repository.AtmCardRepository;
import com.bank.transaction.repository.AtmTerminalRepository;
import com.bank.transaction.repository.TransactionRepository;
import com.bank.transaction.service.ai.FraudDetectionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionService.class);
    private static final BigDecimal DEFAULT_ATM_PER_TXN_LIMIT = new BigDecimal("20000.00");
    private static final BigDecimal DEFAULT_ATM_DAILY_LIMIT = new BigDecimal("40000.00");

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final AtmCardRepository atmCardRepository;
    private final AtmTerminalRepository atmTerminalRepository;
    private final ValidationService validationService;
    private final AccountLockManager lockManager;
    private final AuditService auditService;
    private final FraudDetectionService fraudService;
    private final TransactionBroadcastService broadcastService;
    private final TransactionTemplate transactionTemplate;
    private final Set<String> inFlightTransactionIds = ConcurrentHashMap.newKeySet();

    @PersistenceContext
    private EntityManager entityManager;

    public TransactionService(AccountRepository accountRepository,
                              TransactionRepository transactionRepository,
                              AtmCardRepository atmCardRepository,
                              AtmTerminalRepository atmTerminalRepository,
                              ValidationService validationService,
                              AccountLockManager lockManager,
                              AuditService auditService,
                              FraudDetectionService fraudService,
                              TransactionBroadcastService broadcastService,
                              PlatformTransactionManager transactionManager) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.atmCardRepository = atmCardRepository;
        this.atmTerminalRepository = atmTerminalRepository;
        this.validationService = validationService;
        this.lockManager = lockManager;
        this.auditService = auditService;
        this.fraudService = fraudService;
        this.broadcastService = broadcastService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Executes the complete safe transaction lifecycle:
     * 1. Receive -> 2. Validate -> 3. Check Idempotency -> 4. Begin + Deterministic Lock ->
     * 5. Apply Operation -> 6. Audit + Commit -> 7. Respond.
     */
    public TransactionResponse processTransaction(TransactionRequest request) {
        long startTime = System.currentTimeMillis();
        String threadName = Thread.currentThread().getName();
        String txId = request != null ? request.getTransactionId() : "UNKNOWN";

        log.info("[TXN-START] id={}, type={}, amount={}, src={}, dest={}, thread={}",
                txId,
                request != null ? request.getType() : null,
                request != null ? request.getAmount() : null,
                request != null ? request.getSourceAccount() : null,
                request != null ? request.getDestinationAccount() : null,
                threadName);

        try {
            // Step 2: Validate Request & normalize trimmed IDs
            validationService.validateRequest(request);
            txId = request.getTransactionId();

            // Step 2.5: AI Pre-Commit Anomaly & Fraud Assessment
            FraudAssessmentResult fraudResult = fraudService.assessRisk(request);
            if (fraudResult.fraudFlagged()) {
                throw new BankingException(
                        "Transaction intercepted by AI Fraud Engine: " + String.join("; ", fraudResult.riskFactors()),
                        "ERR_FRAUD_DETECTED",
                        "SECURITY_FRAUD_RISK",
                        HttpStatus.FORBIDDEN
                );
            }

            // Step 3: Check Idempotency & acquire single-flight claim to prevent silent JPA merge() or race duplicates
            final String claimTxId = txId;
            if (!inFlightTransactionIds.add(claimTxId)) {
                throw new DuplicateTransactionException(claimTxId);
            }
            try {
                if (transactionRepository.existsById(claimTxId)) {
                    throw new DuplicateTransactionException(claimTxId);
                }

                // Step 4 & 5: Acquire locks deterministically and execute database transaction
                try (AccountLockManager.OrderedLockPair ignored = lockManager.acquireDeterministicLocks(
                        request.getSourceAccount(), request.getDestinationAccount())) {

                    TransactionResponse response = transactionTemplate.execute(status -> {
                        // Evict any pre-lock cached entities so pessimistic locks always read fresh committed balances
                        if (entityManager != null) {
                            entityManager.clear();
                        }
                        // Secondary database uniqueness check inside transaction
                        if (transactionRepository.existsById(claimTxId)) {
                            throw new DuplicateTransactionException(claimTxId);
                        }

                        return switch (request.getType()) {
                            case DEPOSIT -> executeDeposit(request, threadName, startTime);
                            case WITHDRAWAL -> executeWithdrawal(request, threadName, startTime);
                            case TRANSFER -> executeTransfer(request, threadName, startTime);
                        };
                    });

                    long duration = System.currentTimeMillis() - startTime;
                    auditService.recordAudit(claimTxId, request.getType().name(), threadName, duration, "SUCCESS");

                    // Step 7: Broadcast real-time transaction event via WebSocket
                    if (broadcastService != null) {
                        broadcastService.broadcastCommitted(response, request.getType().name());
                    }

                    log.info("[TXN-SUCCESS] id={}, type={}, duration={}ms, thread={}",
                            claimTxId, request.getType(), duration, threadName);
                    return response;
                }
            } finally {
                inFlightTransactionIds.remove(claimTxId);
            }

        } catch (BankingException be) {
            long duration = System.currentTimeMillis() - startTime;
            auditService.recordFailure(txId, be.getErrorCategory(), be.getErrorCode(), be.getMessage());
            auditService.recordAudit(txId, request != null && request.getType() != null ? request.getType().name() : "UNKNOWN",
                    threadName, duration, "FAILED");

            log.warn("[TXN-FAILED] id={}, code={}, category={}, reason={}, duration={}ms, thread={}",
                    txId, be.getErrorCode(), be.getErrorCategory(), be.getMessage(), duration, threadName);
            throw be;

        } catch (DataIntegrityViolationException dive) {
            long duration = System.currentTimeMillis() - startTime;
            if (txId != null && !"UNKNOWN".equals(txId) && transactionRepository.existsById(txId)) {
                DuplicateTransactionException dup = new DuplicateTransactionException(txId);
                auditService.recordFailure(txId, dup.getErrorCategory(), dup.getErrorCode(), dup.getMessage());
                auditService.recordAudit(txId, request != null && request.getType() != null ? request.getType().name() : "UNKNOWN",
                        threadName, duration, "FAILED");
                throw dup;
            }
            auditService.recordFailure(txId, "DATA_INTEGRITY_ERROR", "ERR_DATA_INTEGRITY", dive.getMessage());
            auditService.recordAudit(txId, request != null && request.getType() != null ? request.getType().name() : "UNKNOWN",
                    threadName, duration, "FAILED");
            throw dive;

        } catch (Exception ex) {
            long duration = System.currentTimeMillis() - startTime;
            auditService.recordFailure(txId, "SYSTEM_ERROR", "ERR_UNHANDLED_EXCEPTION", ex.getMessage());
            auditService.recordAudit(txId, request != null && request.getType() != null ? request.getType().name() : "UNKNOWN",
                    threadName, duration, "FAILED");

            log.error("[TXN-SYSTEM-ERROR] id={}, error={}, duration={}ms, thread={}",
                    txId, ex.getMessage(), duration, threadName, ex);
            throw ex;
        }
    }

    private TransactionResponse executeDeposit(TransactionRequest request, String threadName, long startTime) {
        Account dest = accountRepository.findWithLockByAccountId(request.getDestinationAccount())
                .orElseThrow(() -> new AccountNotFoundException(request.getDestinationAccount()));

        if (dest.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(dest.getAccountId(), dest.getStatus().name());
        }

        if (request.getChannel() == TransactionChannel.ATM && request.getTerminalId() != null) {
            AtmTerminal terminal = atmTerminalRepository.findWithLockByTerminalId(request.getTerminalId())
                    .orElseThrow(() -> new AtmCashUnavailableException("ATM terminal not found: " + request.getTerminalId()));
            if (terminal.getStatus() == AtmTerminalStatus.MAINTENANCE) {
                throw new AtmCashUnavailableException("ATM terminal " + terminal.getTerminalId() + " is under maintenance");
            }
            terminal.setCashAvailable(terminal.getCashAvailable().add(request.getAmount()));
            if (terminal.getStatus() == AtmTerminalStatus.OUT_OF_CASH
                    && terminal.getCashAvailable().compareTo(BigDecimal.ZERO) > 0) {
                terminal.setStatus(AtmTerminalStatus.ONLINE);
            }
            terminal.setUpdatedAt(LocalDateTime.now());
            atmTerminalRepository.save(terminal);
        }

        dest.setBalance(dest.getBalance().add(request.getAmount()));
        dest.setUpdatedAt(LocalDateTime.now());
        accountRepository.save(dest);

        Transaction txn = new Transaction(
                request.getTransactionId(),
                null,
                dest,
                request.getAmount(),
                TransactionType.DEPOSIT,
                TransactionStatus.SUCCESS,
                request.getChannel(),
                request.getTerminalId(),
                LocalDateTime.now()
        );
        transactionRepository.save(txn);

        long duration = System.currentTimeMillis() - startTime;
        return new TransactionResponse(
                txn.getTransactionId(),
                null,
                dest.getAccountId(),
                txn.getAmount(),
                txn.getType(),
                txn.getStatus(),
                "Deposit successful",
                null,
                dest.getBalance(),
                threadName,
                duration,
                LocalDateTime.now(),
                txn.getChannel(),
                txn.getTerminalId()
        );
    }

    private TransactionResponse executeWithdrawal(TransactionRequest request, String threadName, long startTime) {
        Account src = accountRepository.findWithLockByAccountId(request.getSourceAccount())
                .orElseThrow(() -> new AccountNotFoundException(request.getSourceAccount()));

        if (src.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(src.getAccountId(), src.getStatus().name());
        }

        if (request.getChannel() == TransactionChannel.ATM) {
            enforceAtmWithdrawalLimitsLocked(src.getAccountId(), request.getAmount());
        }

        // Mandatory check: balance >= requested amount
        if (src.getBalance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    src.getAccountId(),
                    request.getAmount().toPlainString(),
                    src.getBalance().toPlainString()
            );
        }

        if (request.getChannel() == TransactionChannel.ATM && request.getTerminalId() != null) {
            AtmTerminal terminal = atmTerminalRepository.findWithLockByTerminalId(request.getTerminalId())
                    .orElseThrow(() -> new AtmCashUnavailableException("ATM terminal not found: " + request.getTerminalId()));
            if (terminal.getStatus() == AtmTerminalStatus.MAINTENANCE) {
                throw new AtmCashUnavailableException("ATM terminal " + terminal.getTerminalId() + " is under maintenance");
            }
            if (terminal.getCashAvailable().compareTo(request.getAmount()) < 0) {
                throw new AtmCashUnavailableException(
                        "ATM terminal " + terminal.getTerminalId() + " has insufficient cash (available: ₹"
                                + terminal.getCashAvailable().toPlainString() + ")"
                );
            }
            BigDecimal remainingCash = terminal.getCashAvailable().subtract(request.getAmount());
            terminal.setCashAvailable(remainingCash);
            if (remainingCash.compareTo(BigDecimal.ZERO) == 0) {
                terminal.setStatus(AtmTerminalStatus.OUT_OF_CASH);
            }
            terminal.setUpdatedAt(LocalDateTime.now());
            atmTerminalRepository.save(terminal);
        }

        src.setBalance(src.getBalance().subtract(request.getAmount()));
        src.setUpdatedAt(LocalDateTime.now());
        accountRepository.save(src);

        Transaction txn = new Transaction(
                request.getTransactionId(),
                src,
                null,
                request.getAmount(),
                TransactionType.WITHDRAWAL,
                TransactionStatus.SUCCESS,
                request.getChannel(),
                request.getTerminalId(),
                LocalDateTime.now()
        );
        transactionRepository.save(txn);

        long duration = System.currentTimeMillis() - startTime;
        return new TransactionResponse(
                txn.getTransactionId(),
                src.getAccountId(),
                null,
                txn.getAmount(),
                txn.getType(),
                txn.getStatus(),
                "Withdrawal successful",
                src.getBalance(),
                null,
                threadName,
                duration,
                LocalDateTime.now(),
                txn.getChannel(),
                txn.getTerminalId()
        );
    }

    private TransactionResponse executeTransfer(TransactionRequest request, String threadName, long startTime) {
        // Enforce deterministic row-level DB lock acquisition order (lower account ID first)
        String srcId = request.getSourceAccount();
        String destId = request.getDestinationAccount();

        Account firstLocked;
        Account secondLocked;

        if (srcId.compareTo(destId) < 0) {
            firstLocked = accountRepository.findWithLockByAccountId(srcId)
                    .orElseThrow(() -> new AccountNotFoundException(srcId));
            secondLocked = accountRepository.findWithLockByAccountId(destId)
                    .orElseThrow(() -> new AccountNotFoundException(destId));
        } else {
            secondLocked = accountRepository.findWithLockByAccountId(destId)
                    .orElseThrow(() -> new AccountNotFoundException(destId));
            firstLocked = accountRepository.findWithLockByAccountId(srcId)
                    .orElseThrow(() -> new AccountNotFoundException(srcId));
        }

        Account src = srcId.equals(firstLocked.getAccountId()) ? firstLocked : secondLocked;
        Account dest = destId.equals(firstLocked.getAccountId()) ? firstLocked : secondLocked;

        if (src.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(src.getAccountId(), src.getStatus().name());
        }
        if (dest.getStatus() != AccountStatus.ACTIVE) {
            throw new AccountInactiveException(dest.getAccountId(), dest.getStatus().name());
        }

        if (src.getBalance().compareTo(request.getAmount()) < 0) {
            throw new InsufficientBalanceException(
                    src.getAccountId(),
                    request.getAmount().toPlainString(),
                    src.getBalance().toPlainString()
            );
        }

        src.setBalance(src.getBalance().subtract(request.getAmount()));
        dest.setBalance(dest.getBalance().add(request.getAmount()));

        src.setUpdatedAt(LocalDateTime.now());
        dest.setUpdatedAt(LocalDateTime.now());

        accountRepository.save(src);
        accountRepository.save(dest);

        Transaction txn = new Transaction(
                request.getTransactionId(),
                src,
                dest,
                request.getAmount(),
                TransactionType.TRANSFER,
                TransactionStatus.SUCCESS,
                request.getChannel(),
                request.getTerminalId(),
                LocalDateTime.now()
        );
        transactionRepository.save(txn);

        long duration = System.currentTimeMillis() - startTime;
        return new TransactionResponse(
                txn.getTransactionId(),
                src.getAccountId(),
                dest.getAccountId(),
                txn.getAmount(),
                txn.getType(),
                txn.getStatus(),
                "Transfer successful",
                src.getBalance(),
                dest.getBalance(),
                threadName,
                duration,
                LocalDateTime.now(),
                txn.getChannel(),
                txn.getTerminalId()
        );
    }

    /**
     * Evaluates ATM per-transaction and daily cumulative caps inside the pessimistic account lock
     * so concurrent ATM withdrawals cannot race past the daily cap.
     */
    private void enforceAtmWithdrawalLimitsLocked(String accountId, BigDecimal requestedAmount) {
        List<AtmCard> cards = atmCardRepository.findByAccountAccountId(accountId);
        AtmCard activeCard = cards.stream()
                .filter(c -> c.getStatus() == AtmCardStatus.ACTIVE)
                .findFirst()
                .orElse(cards.isEmpty() ? null : cards.get(0));

        BigDecimal perTxnLimit = activeCard != null ? activeCard.getPerTxnLimit() : DEFAULT_ATM_PER_TXN_LIMIT;
        BigDecimal dailyLimit = activeCard != null ? activeCard.getDailyLimit() : DEFAULT_ATM_DAILY_LIMIT;

        if (requestedAmount.compareTo(perTxnLimit) > 0) {
            throw new AtmLimitExceededException(
                    "ATM withdrawal of ₹" + requestedAmount.toPlainString()
                            + " exceeds per-transaction limit of ₹" + perTxnLimit.toPlainString()
            );
        }

        LocalDateTime startOfDay = LocalDateTime.now().toLocalDate().atStartOfDay();
        BigDecimal withdrawnToday = transactionRepository.sumAmountSinceByAccountAndChannel(
                accountId,
                TransactionChannel.ATM,
                TransactionType.WITHDRAWAL,
                TransactionStatus.SUCCESS,
                startOfDay
        );
        if (withdrawnToday == null) {
            withdrawnToday = BigDecimal.ZERO;
        }

        BigDecimal projectedDaily = withdrawnToday.add(requestedAmount);
        if (projectedDaily.compareTo(dailyLimit) > 0) {
            BigDecimal remaining = dailyLimit.subtract(withdrawnToday).max(BigDecimal.ZERO);
            throw new AtmLimitExceededException(
                    "ATM daily withdrawal limit of ₹" + dailyLimit.toPlainString()
                            + " exceeded (used today: ₹" + withdrawnToday.toPlainString()
                            + ", remaining: ₹" + remaining.toPlainString() + ")"
            );
        }
    }
}
