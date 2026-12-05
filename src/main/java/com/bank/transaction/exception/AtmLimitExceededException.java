package com.bank.transaction.exception;

import org.springframework.http.HttpStatus;

public class AtmLimitExceededException extends BankingException {

    public AtmLimitExceededException(String message) {
        super(message, "ERR_ATM_LIMIT_EXCEEDED", "BUSINESS_RULE_VIOLATION", HttpStatus.BAD_REQUEST);
    }
}
