package com.bank.transaction.dto.atm;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record AtmDepositRequest(
        @NotBlank(message = "transactionId is required")
        String transactionId,
        @NotBlank(message = "cardNumber is required")
        String cardNumber,
        @NotBlank(message = "PIN is required")
        String pin,
        @NotNull(message = "amount is required")
        @DecimalMin(value = "100.00", message = "ATM cash deposit minimum is ₹100.00")
        BigDecimal amount,
        String terminalId
) {}
