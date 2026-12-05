package com.bank.transaction.exception;

import org.springframework.http.HttpStatus;

public class CardBlockedException extends BankingException {

    public CardBlockedException(String cardNumberMasked, String reason) {
        super("ATM Card " + cardNumberMasked + " is blocked: " + reason,
                "ERR_ATM_CARD_BLOCKED",
                "ATM_SECURITY_ERROR",
                HttpStatus.FORBIDDEN);
    }
}
