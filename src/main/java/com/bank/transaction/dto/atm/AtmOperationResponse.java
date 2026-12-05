package com.bank.transaction.dto.atm;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

public record AtmOperationResponse(
        String transactionId,
        String operation,
        String channel,
        String terminalId,
        String maskedCardNumber,
        String accountId,
        BigDecimal amount,
        BigDecimal remainingBalance,
        BigDecimal remainingDailyLimit,
        Map<String, Integer> noteBreakdown,
        String threadName,
        long durationMs,
        String message,
        LocalDateTime timestamp
) {}
