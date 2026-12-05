package com.bank.transaction.exception;

import org.springframework.http.HttpStatus;

public class InvalidPinException extends BankingException {

    public InvalidPinException(String message) {
        super(message, "ERR_ATM_INVALID_PIN", "ATM_SECURITY_ERROR", HttpStatus.UNAUTHORIZED);
    }
}
