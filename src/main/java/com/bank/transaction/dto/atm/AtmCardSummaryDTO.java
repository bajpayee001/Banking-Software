package com.bank.transaction.dto.atm;

import com.bank.transaction.model.AtmCardStatus;

import java.math.BigDecimal;

public record AtmCardSummaryDTO(
        String cardId,
        String maskedCardNumber,
        String cardNumber,
        String accountId,
        String accountNumber,
        BigDecimal accountBalance,
        BigDecimal perTxnLimit,
        BigDecimal dailyLimit,
        BigDecimal usedToday,
        BigDecimal remainingDailyLimit,
        AtmCardStatus status,
        int failedPinAttempts
) {}
