package com.bank.transaction.service;

import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.exception.AtmLimitExceededException;
import com.bank.transaction.exception.InvalidTransactionException;
import com.bank.transaction.model.TransactionChannel;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class ValidationService {

    private static final BigDecimal ATM_DENOMINATION = new BigDecimal("100.00");

    public void validateRequest(TransactionRequest request) {
        if (request == null) {
            throw new InvalidTransactionException("Transaction request body cannot be null");
        }

        if (request.getTransactionId() == null || request.getTransactionId().trim().isEmpty()) {
            throw new InvalidTransactionException("Transaction ID is mandatory and must not be blank");
        }
        request.setTransactionId(request.getTransactionId().trim());

        if (request.getSourceAccount() != null) {
            request.setSourceAccount(request.getSourceAccount().trim());
        }
        if (request.getDestinationAccount() != null) {
            request.setDestinationAccount(request.getDestinationAccount().trim());
        }
        if (request.getTerminalId() != null) {
            String trimmedTerminal = request.getTerminalId().trim();
            request.setTerminalId(trimmedTerminal.isEmpty() ? null : trimmedTerminal);
        }

        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidTransactionException("Transaction amount must be strictly greater than zero");
        }
        if (request.getAmount().stripTrailingZeros().scale() > 2) {
            throw new InvalidTransactionException("Transaction amount cannot exceed 2 decimal places");
        }

        if (request.getType() == null) {
            throw new InvalidTransactionException("Transaction type is mandatory (DEPOSIT, WITHDRAWAL, TRANSFER)");
        }

        if (request.getChannel() == TransactionChannel.ATM
                && (request.getType() == com.bank.transaction.model.TransactionType.WITHDRAWAL
                || request.getType() == com.bank.transaction.model.TransactionType.DEPOSIT)) {
            if (request.getAmount().remainder(ATM_DENOMINATION).compareTo(BigDecimal.ZERO) != 0) {
                throw new AtmLimitExceededException(
                        "ATM cash transactions must be in multiples of ₹100 (requested: ₹" + request.getAmount().toPlainString() + ")"
                );
            }
        }

        switch (request.getType()) {
            case DEPOSIT -> {
                if (request.getDestinationAccount() == null || request.getDestinationAccount().trim().isEmpty()) {
                    throw new InvalidTransactionException("Destination account is required for DEPOSIT");
                }
            }
            case WITHDRAWAL -> {
                if (request.getSourceAccount() == null || request.getSourceAccount().trim().isEmpty()) {
                    throw new InvalidTransactionException("Source account is required for WITHDRAWAL");
                }
            }
            case TRANSFER -> {
                if (request.getSourceAccount() == null || request.getSourceAccount().trim().isEmpty()) {
                    throw new InvalidTransactionException("Source account is required for TRANSFER");
                }
                if (request.getDestinationAccount() == null || request.getDestinationAccount().trim().isEmpty()) {
                    throw new InvalidTransactionException("Destination account is required for TRANSFER");
                }
                if (request.getSourceAccount().trim().equalsIgnoreCase(request.getDestinationAccount().trim())) {
                    throw new InvalidTransactionException("Source and Destination accounts cannot be the same for TRANSFER");
                }
            }
        }
    }
}
