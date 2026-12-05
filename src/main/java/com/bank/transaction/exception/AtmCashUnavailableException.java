package com.bank.transaction.exception;

import org.springframework.http.HttpStatus;

public class AtmCashUnavailableException extends BankingException {

    public AtmCashUnavailableException(String message) {
        super(message, "ERR_ATM_OUT_OF_CASH", "ATM_TERMINAL_ERROR", HttpStatus.SERVICE_UNAVAILABLE);
    }
}
