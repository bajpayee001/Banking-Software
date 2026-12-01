package com.bank.transaction.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record TransactionHistoryItemDTO(
        String transactionId,
        String operationType,
        String sourceAccount,
        String destinationAccount,
        BigDecimal amount,
        String status, // SUCCESS, FAILED, REJECTED
        String details,
        LocalDateTime timestamp
) {}
