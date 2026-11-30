package com.bank.transaction.logging;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

public class PiiMaskingConverter extends ClassicConverter {

    private final PiiDataSanitizer sanitizer = new PiiDataSanitizer();

    @Override
    public String convert(ILoggingEvent event) {
        if (event == null || event.getFormattedMessage() == null) {
            return "";
        }
        return sanitizer.sanitize(event.getFormattedMessage());
    }
}
