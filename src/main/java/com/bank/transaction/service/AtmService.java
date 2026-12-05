package com.bank.transaction.service;

import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.dto.atm.*;
import com.bank.transaction.exception.*;
import com.bank.transaction.model.*;
import com.bank.transaction.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AtmService {

    private static final Logger log = LoggerFactory.getLogger(AtmService.class);
    private static final String DEFAULT_TERMINAL_ID = "ATM-DEL-01";
    private static final int MAX_FAILED_PIN_ATTEMPTS = 3;

    private final AtmCardRepository atmCardRepository;
    private final AtmTerminalRepository atmTerminalRepository;
    private final TransactionRepository transactionRepository;
    private final UserRepository userRepository;
    private final TransactionService transactionService;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate requiresNewTemplate;

    public AtmService(AtmCardRepository atmCardRepository,
                      AtmTerminalRepository atmTerminalRepository,
                      TransactionRepository transactionRepository,
                      UserRepository userRepository,
                      TransactionService transactionService,
                      AuditService auditService,
                      PasswordEncoder passwordEncoder,
                      PlatformTransactionManager transactionManager) {
        this.atmCardRepository = atmCardRepository;
        this.atmTerminalRepository = atmTerminalRepository;
        this.transactionRepository = transactionRepository;
        this.userRepository = userRepository;
        this.transactionService = transactionService;
        this.auditService = auditService;
        this.passwordEncoder = passwordEncoder;
        this.requiresNewTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public AtmOperationResponse withdraw(AtmWithdrawRequest request) {
        long startTime = System.currentTimeMillis();
        String terminalId = normalizeTerminal(request.terminalId());
        String txId = request.transactionId() != null ? request.transactionId().trim() : "UNKNOWN";

        AtmCard authenticatedCard = authenticateCardAndPin(request.cardNumber(), request.pin(), txId, "ATM_WITHDRAWAL", startTime);

        TransactionRequest txnReq = new TransactionRequest(
                txId,
                authenticatedCard.getAccount().getAccountId(),
                null,
                request.amount(),
                TransactionType.WITHDRAWAL,
                TransactionChannel.ATM,
                terminalId
        );

        TransactionResponse txnResp = transactionService.processTransaction(txnReq);
        BigDecimal remainingDailyLimit = computeRemainingDailyLimit(
                authenticatedCard.getAccount().getAccountId(),
                authenticatedCard.getDailyLimit()
        );

        return new AtmOperationResponse(
                txnResp.transactionId(),
                "ATM_WITHDRAWAL",
                TransactionChannel.ATM.name(),
                terminalId,
                maskCardNumber(authenticatedCard.getCardNumber()),
                authenticatedCard.getAccount().getAccountId(),
                txnResp.amount(),
                txnResp.remainingSourceBalance(),
                remainingDailyLimit,
                calculateNoteBreakdown(txnResp.amount()),
                txnResp.threadName(),
                txnResp.durationMs(),
                "Cash dispensed cleanly from " + terminalId,
                txnResp.timestamp()
        );
    }

    public AtmOperationResponse deposit(AtmDepositRequest request) {
        long startTime = System.currentTimeMillis();
        String terminalId = normalizeTerminal(request.terminalId());
        String txId = request.transactionId() != null ? request.transactionId().trim() : "UNKNOWN";

        AtmCard authenticatedCard = authenticateCardAndPin(request.cardNumber(), request.pin(), txId, "ATM_DEPOSIT", startTime);

        TransactionRequest txnReq = new TransactionRequest(
                txId,
                null,
                authenticatedCard.getAccount().getAccountId(),
                request.amount(),
                TransactionType.DEPOSIT,
                TransactionChannel.ATM,
                terminalId
        );

        TransactionResponse txnResp = transactionService.processTransaction(txnReq);
        BigDecimal remainingDailyLimit = computeRemainingDailyLimit(
                authenticatedCard.getAccount().getAccountId(),
                authenticatedCard.getDailyLimit()
        );

        return new AtmOperationResponse(
                txnResp.transactionId(),
                "ATM_DEPOSIT",
                TransactionChannel.ATM.name(),
                terminalId,
                maskCardNumber(authenticatedCard.getCardNumber()),
                authenticatedCard.getAccount().getAccountId(),
                txnResp.amount(),
                txnResp.remainingDestinationBalance(),
                remainingDailyLimit,
                calculateNoteBreakdown(txnResp.amount()),
                txnResp.threadName(),
                txnResp.durationMs(),
                "Cash deposited via " + terminalId,
                txnResp.timestamp()
        );
    }

    public AtmOperationResponse balanceInquiry(AtmBalanceRequest request) {
        long startTime = System.currentTimeMillis();
        String terminalId = normalizeTerminal(request.terminalId());
        String txId = "ATM-BAL-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        AtmCard card = authenticateCardAndPin(request.cardNumber(), request.pin(), txId, "ATM_BALANCE_INQUIRY", startTime);
        Account acc = card.getAccount();
        BigDecimal remainingDaily = computeRemainingDailyLimit(acc.getAccountId(), card.getDailyLimit());

        long duration = System.currentTimeMillis() - startTime;
        auditService.recordAudit(txId, "ATM_BALANCE_INQUIRY", Thread.currentThread().getName(), duration, "SUCCESS");

        return new AtmOperationResponse(
                txId,
                "ATM_BALANCE_INQUIRY",
                TransactionChannel.ATM.name(),
                terminalId,
                maskCardNumber(card.getCardNumber()),
                acc.getAccountId(),
                BigDecimal.ZERO,
                acc.getBalance(),
                remainingDaily,
                Map.of(),
                Thread.currentThread().getName(),
                duration,
                "Balance inquiry verified for card " + maskCardNumber(card.getCardNumber()),
                LocalDateTime.now()
        );
    }

    public String changePin(AtmPinChangeRequest request) {
        long startTime = System.currentTimeMillis();
        String txId = "ATM-PIN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        if (request.newPin() == null || !request.newPin().matches("\\d{4}")) {
            throw new InvalidTransactionException("New ATM PIN must be exactly 4 digits");
        }
        if (request.oldPin().equals(request.newPin())) {
            throw new InvalidTransactionException("New ATM PIN must differ from the current PIN");
        }

        // Authenticate first in REQUIRES_NEW so wrong old PIN increments failed-attempt counter reliably
        AtmCard card = authenticateCardAndPin(request.cardNumber(), request.oldPin(), txId, "ATM_PIN_CHANGE", startTime);

        requiresNewTemplate.executeWithoutResult(status -> {
            AtmCard lockedCard = atmCardRepository.findWithLockByCardId(card.getCardId())
                    .orElseThrow(() -> new BankingException("ATM card not found", "ERR_ATM_CARD_NOT_FOUND",
                            "ATM_SECURITY_ERROR", HttpStatus.NOT_FOUND));
            lockedCard.setPinHash(passwordEncoder.encode(request.newPin()));
            lockedCard.setUpdatedAt(LocalDateTime.now());
            atmCardRepository.save(lockedCard);
        });

        auditService.recordAudit(txId, "ATM_PIN_CHANGE", Thread.currentThread().getName(),
                System.currentTimeMillis() - startTime, "SUCCESS");
        return "ATM PIN updated successfully for card " + maskCardNumber(card.getCardNumber());
    }

    @Transactional(readOnly = true)
    public List<AtmCardSummaryDTO> getCardsForUser(String username, boolean isAdmin) {
        List<AtmCard> cards;
        if (isAdmin) {
            cards = atmCardRepository.findAll();
        } else {
            User user = userRepository.findByUsername(username)
                    .orElseThrow(() -> new BankingException("User not found", "ERR_USER_NOT_FOUND",
                            "SECURITY_ERROR", HttpStatus.NOT_FOUND));
            if (user.getCustomer() == null) {
                return List.of();
            }
            cards = atmCardRepository.findByAccountCustomerCustomerId(user.getCustomer().getCustomerId());
        }
        return cards.stream().map(this::toSummaryDTO).toList();
    }

    @Transactional(readOnly = true)
    public List<AtmTerminal> getAllTerminals() {
        return atmTerminalRepository.findAll();
    }

    @Transactional
    public AtmCardSummaryDTO unblockCard(String cardId) {
        AtmCard card = atmCardRepository.findWithLockByCardId(cardId)
                .orElseThrow(() -> new BankingException("ATM card not found: " + cardId,
                        "ERR_ATM_CARD_NOT_FOUND", "ATM_SECURITY_ERROR", HttpStatus.NOT_FOUND));
        card.setStatus(AtmCardStatus.ACTIVE);
        card.setFailedPinAttempts(0);
        card.setUpdatedAt(LocalDateTime.now());
        atmCardRepository.save(card);
        log.info("[ATM-ADMIN] Unblocked ATM card {}", cardId);
        return toSummaryDTO(card);
    }

    @Transactional
    public AtmTerminal refillTerminal(String terminalId, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException("Refill amount must be strictly positive");
        }
        AtmTerminal terminal = atmTerminalRepository.findWithLockByTerminalId(terminalId)
                .orElseThrow(() -> new AtmCashUnavailableException("ATM terminal not found: " + terminalId));
        terminal.setCashAvailable(terminal.getCashAvailable().add(amount));
        terminal.setStatus(AtmTerminalStatus.ONLINE);
        terminal.setUpdatedAt(LocalDateTime.now());
        atmTerminalRepository.save(terminal);
        log.info("[ATM-ADMIN] Refilled terminal {} with ₹{}, new reserve=₹{}",
                terminalId, amount.toPlainString(), terminal.getCashAvailable().toPlainString());
        return terminal;
    }

    public AtmCardSummaryDTO toSummaryDTO(AtmCard card) {
        Account acc = card.getAccount();
        BigDecimal usedToday = queryWithdrawnToday(acc.getAccountId());
        BigDecimal remainingDaily = card.getDailyLimit().subtract(usedToday).max(BigDecimal.ZERO);
        return new AtmCardSummaryDTO(
                card.getCardId(),
                maskCardNumber(card.getCardNumber()),
                card.getCardNumber(),
                acc.getAccountId(),
                acc.getAccountNumber(),
                acc.getBalance(),
                card.getPerTxnLimit(),
                card.getDailyLimit(),
                usedToday,
                remainingDaily,
                card.getStatus(),
                card.getFailedPinAttempts()
        );
    }

    /**
     * Authenticates card status and BCrypt PIN while keeping slow BCrypt verification outside DB row locks
     * for valid PINs, acquiring an isolated REQUIRES_NEW pessimistic lock only on failed attempts or resets.
     */
    private AtmCard authenticateCardAndPin(String rawCardNumber, String rawPin, String txId, String opType, long startTime) {
        String cardNumber = rawCardNumber != null ? rawCardNumber.trim() : "";

        AtmCard fastCard = atmCardRepository.findByCardNumber(cardNumber).orElse(null);
        if (fastCard != null
                && fastCard.getStatus() == AtmCardStatus.ACTIVE
                && fastCard.getFailedPinAttempts() == 0
                && rawPin != null
                && passwordEncoder.matches(rawPin, fastCard.getPinHash())) {
            return fastCard;
        }

        PinAuthOutcome outcome = requiresNewTemplate.execute(status -> {
            AtmCard card = atmCardRepository.findWithLockByCardNumber(cardNumber).orElse(null);
            if (card == null) {
                return new PinAuthOutcome(null, new BankingException(
                        "ATM card not recognized", "ERR_ATM_CARD_NOT_FOUND", "ATM_SECURITY_ERROR", HttpStatus.NOT_FOUND));
            }
            if (card.getStatus() == AtmCardStatus.BLOCKED || card.getStatus() == AtmCardStatus.EXPIRED) {
                return new PinAuthOutcome(null, new CardBlockedException(
                        maskCardNumber(card.getCardNumber()), "card status is " + card.getStatus()));
            }
            if (rawPin == null || !passwordEncoder.matches(rawPin, card.getPinHash())) {
                int attempts = card.getFailedPinAttempts() + 1;
                card.setFailedPinAttempts(attempts);
                card.setUpdatedAt(LocalDateTime.now());
                if (attempts >= MAX_FAILED_PIN_ATTEMPTS) {
                    card.setStatus(AtmCardStatus.BLOCKED);
                    atmCardRepository.saveAndFlush(card);
                    return new PinAuthOutcome(null, new CardBlockedException(
                            maskCardNumber(card.getCardNumber()), "maximum invalid PIN attempts (3) exceeded"));
                }
                atmCardRepository.saveAndFlush(card);
                int remainingAttempts = MAX_FAILED_PIN_ATTEMPTS - attempts;
                return new PinAuthOutcome(null, new InvalidPinException(
                        "Incorrect ATM PIN. Remaining attempts before card block: " + remainingAttempts));
            }
            if (card.getFailedPinAttempts() > 0) {
                card.setFailedPinAttempts(0);
                card.setUpdatedAt(LocalDateTime.now());
                atmCardRepository.saveAndFlush(card);
            }
            return new PinAuthOutcome(card, null);
        });

        if (outcome != null && outcome.error() != null) {
            BankingException ex = outcome.error();
            long duration = System.currentTimeMillis() - startTime;
            auditService.recordFailure(txId, ex.getErrorCategory(), ex.getErrorCode(), ex.getMessage());
            auditService.recordAudit(txId, opType, Thread.currentThread().getName(), duration, "FAILED");
            throw ex;
        }
        return outcome != null ? outcome.card() : null;
    }

    private BigDecimal computeRemainingDailyLimit(String accountId, BigDecimal dailyLimit) {
        BigDecimal usedToday = queryWithdrawnToday(accountId);
        return dailyLimit.subtract(usedToday).max(BigDecimal.ZERO);
    }

    private BigDecimal queryWithdrawnToday(String accountId) {
        LocalDateTime startOfDay = LocalDateTime.now().toLocalDate().atStartOfDay();
        BigDecimal sum = transactionRepository.sumAmountSinceByAccountAndChannel(
                accountId,
                TransactionChannel.ATM,
                TransactionType.WITHDRAWAL,
                TransactionStatus.SUCCESS,
                startOfDay
        );
        return sum != null ? sum : BigDecimal.ZERO;
    }

    private Map<String, Integer> calculateNoteBreakdown(BigDecimal amount) {
        Map<String, Integer> notes = new LinkedHashMap<>();
        int remaining = amount.intValue();
        int n500 = remaining / 500;
        if (n500 > 0) {
            notes.put("500", n500);
            remaining %= 500;
        }
        int n200 = remaining / 200;
        if (n200 > 0) {
            notes.put("200", n200);
            remaining %= 200;
        }
        int n100 = remaining / 100;
        if (n100 > 0) {
            notes.put("100", n100);
        }
        return notes;
    }

    private String normalizeTerminal(String terminalId) {
        if (terminalId == null || terminalId.trim().isEmpty()) {
            return DEFAULT_TERMINAL_ID;
        }
        return terminalId.trim();
    }

    public static String maskCardNumber(String cardNumber) {
        if (cardNumber == null || cardNumber.length() < 4) {
            return "****";
        }
        String last4 = cardNumber.substring(cardNumber.length() - 4);
        return "****-****-****-" + last4;
    }

    private record PinAuthOutcome(AtmCard card, BankingException error) {}
}
