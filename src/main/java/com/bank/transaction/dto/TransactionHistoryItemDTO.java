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
        LocalDateTime timestamp,
        String channel
) {
    public TransactionHistoryItemDTO(
            String transactionId,
            String operationType,
            String sourceAccount,
            String destinationAccount,
            BigDecimal amount,
            String status,
            String details,
            LocalDateTime timestamp) {
        this(transactionId, operationType, sourceAccount, destinationAccount,
                amount, status, details, timestamp, "INTERNET_BANKING");
    }
}
