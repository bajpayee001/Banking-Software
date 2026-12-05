package com.bank.transaction.dto.atm;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record AtmPinChangeRequest(
        @NotBlank(message = "cardNumber is required")
        String cardNumber,
        @NotBlank(message = "Current PIN is required")
        String oldPin,
        @NotBlank(message = "New PIN is required")
        @Pattern(regexp = "\\d{4}", message = "ATM PIN must be exactly 4 digits")
        String newPin
) {}
