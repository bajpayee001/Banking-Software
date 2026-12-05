package com.bank.transaction.dto.atm;

import jakarta.validation.constraints.NotBlank;

public record AtmBalanceRequest(
        @NotBlank(message = "cardNumber is required")
        String cardNumber,
        @NotBlank(message = "PIN is required")
        String pin,
        String terminalId
) {}
