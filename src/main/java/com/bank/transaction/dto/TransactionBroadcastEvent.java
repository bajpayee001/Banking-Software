package com.bank.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TransactionBroadcastEvent(
        String eventType, // COMMITTED, FAILED
        String transactionId,
        String sourceAccountId,
        String destinationAccountId,
        BigDecimal amount,
        String type,
        BigDecimal remainingSourceBalance,
        BigDecimal remainingDestinationBalance,
        String status,
        String failureReason,
        LocalDateTime timestamp
) {}
