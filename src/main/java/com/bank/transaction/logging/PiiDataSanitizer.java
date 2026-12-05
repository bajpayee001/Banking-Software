package com.bank.transaction.logging;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
public class PiiDataSanitizer {

    private static final Pattern PASSWORD_PATTERN =
            Pattern.compile("(?i)(password|secret|token|credential|pin|newPin|oldPin)[\"\\s:=]+([^\\s,\"}]+)");

    private static final Pattern TOTP_PATTERN =
            Pattern.compile("(?i)(totp|otp|code)[\"\\s:=]+(\\d{6})");

    private static final Pattern CARD_PATTERN =
            Pattern.compile("\\b(?:\\d[ -]*?){12,16}\\b|\\b\\d{4}-[Xx*]{4}-[Xx*]{4}-\\d{4}\\b");

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("(?i)\\b([a-zA-Z0-9._%+-]{1,3})[a-zA-Z0-9._%+-]*@([a-zA-Z0-9.-]+\\.[a-zA-Z]{2,})\\b");

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9-_=.]+");

    /**
     * Sanitizes raw log messages or strings by masking PII, passwords, and sensitive credentials.
     */
    public String sanitize(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }

        String sanitized = message;

        // Mask Bearer tokens
        sanitized = BEARER_PATTERN.matcher(sanitized).replaceAll("Bearer ***MASKED_TOKEN***");

        // Mask passwords / secrets
        sanitized = PASSWORD_PATTERN.matcher(sanitized).replaceAll("$1=***MASKED***");

        // Mask 2FA TOTP codes
        sanitized = TOTP_PATTERN.matcher(sanitized).replaceAll("$1=******");

        // Mask credit cards
        sanitized = CARD_PATTERN.matcher(sanitized).replaceAll("****-****-****-****");

        // Mask email addresses
        sanitized = EMAIL_PATTERN.matcher(sanitized).replaceAll("$1***@$2");

        return sanitized;
    }
}
