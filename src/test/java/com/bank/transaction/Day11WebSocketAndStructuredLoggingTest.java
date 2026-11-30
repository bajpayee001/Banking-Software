package com.bank.transaction;

import com.bank.transaction.dto.TransactionBroadcastEvent;
import com.bank.transaction.dto.TransactionRequest;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.logging.PiiDataSanitizer;
import com.bank.transaction.logging.PiiMaskingConverter;
import com.bank.transaction.model.TransactionType;
import com.bank.transaction.service.TransactionBroadcastService;
import com.bank.transaction.service.TransactionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

@SpringBootTest
class Day11WebSocketAndStructuredLoggingTest {

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private TransactionBroadcastService transactionBroadcastService;

    @Autowired
    private PiiDataSanitizer piiDataSanitizer;

    @MockBean
    private SimpMessagingTemplate messagingTemplate;

    @Test
    @DisplayName("Checkpoint 11.1: WebSocket Configuration & Broadcast Service Beans Initialization")
    void testWebSocketBeansInitialization() {
        assertThat(transactionBroadcastService).isNotNull();
        assertThat(messagingTemplate).isNotNull();
        assertThat(piiDataSanitizer).isNotNull();
    }

    @Test
    @DisplayName("Checkpoint 11.2: Real-Time Transaction Push Broadcast via WebSocket (/topic/transactions)")
    void testRealTimeTransactionWebSocketBroadcast() {
        String testTxnId = "WS-TXN-" + UUID.randomUUID().toString().substring(0, 8);
        String targetAccount = "ACC2004";
        BigDecimal amount = new BigDecimal("250.00");

        TransactionRequest req = new TransactionRequest(
                testTxnId, null, targetAccount, amount, TransactionType.DEPOSIT
        );

        TransactionResponse resp = transactionService.processTransaction(req);
        assertThat(resp).isNotNull();

        // Verify that SimpMessagingTemplate received a broadcast to /topic/transactions
        ArgumentCaptor<TransactionBroadcastEvent> eventCaptor = ArgumentCaptor.forClass(TransactionBroadcastEvent.class);
        verify(messagingTemplate, atLeastOnce()).convertAndSend(
                eq(TransactionBroadcastService.TOPIC_TRANSACTIONS),
                eventCaptor.capture()
        );

        TransactionBroadcastEvent capturedEvent = eventCaptor.getValue();
        assertThat(capturedEvent.transactionId()).isEqualTo(testTxnId);
        assertThat(capturedEvent.eventType()).isEqualTo("COMMITTED");
        assertThat(capturedEvent.status()).isEqualTo("SUCCESS");
        assertThat(capturedEvent.amount()).isEqualByComparingTo(amount);
        assertThat(capturedEvent.destinationAccountId()).isEqualTo(targetAccount);
    }

    @Test
    @DisplayName("Checkpoint 11.3: PII Masking Engine - Passwords, Tokens, Cards, and TOTP Sanitization")
    void testPiiMaskingAndDataSanitization() {
        // 1. Password & secrets masking
        String rawPasswordLog = "User registration: username=john, password=MySecretP@ss123, role=ROLE_USER";
        String sanitizedPassword = piiDataSanitizer.sanitize(rawPasswordLog);
        assertThat(sanitizedPassword).doesNotContain("MySecretP@ss123");
        assertThat(sanitizedPassword).contains("password=***MASKED***");

        // 2. Bearer JWT token masking
        String rawJwtLog = "Authorization header: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.e30.abcdef";
        String sanitizedJwt = piiDataSanitizer.sanitize(rawJwtLog);
        assertThat(sanitizedJwt).doesNotContain("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9");
        assertThat(sanitizedJwt).contains("Bearer ***MASKED_TOKEN***");

        // 3. 2FA TOTP code masking
        String rawTotpLog = "2FA verification request: username=john, code=789012, factor=totp";
        String sanitizedTotp = piiDataSanitizer.sanitize(rawTotpLog);
        assertThat(sanitizedTotp).doesNotContain("789012");
        assertThat(sanitizedTotp).contains("code=******");

        // 4. Credit card number masking
        String rawCardLog = "Payment method: 4111 2222 3333 4444";
        String sanitizedCard = piiDataSanitizer.sanitize(rawCardLog);
        assertThat(sanitizedCard).doesNotContain("4111 2222 3333 4444");
        assertThat(sanitizedCard).contains("****-****-****-****");

        // 5. Customer email masking
        String rawEmailLog = "Customer contact: parthbajpayee0406@gmail.com";
        String sanitizedEmail = piiDataSanitizer.sanitize(rawEmailLog);
        assertThat(sanitizedEmail).doesNotContain("parthbajpayee0406@gmail.com");
        assertThat(sanitizedEmail).contains("par***@gmail.com");
    }

    @Test
    @DisplayName("Checkpoint 11.4: Structured Logback Converter - Transform Masking Verification")
    void testLogbackConverterTransformation() {
        PiiMaskingConverter converter = new PiiMaskingConverter();
        ch.qos.logback.classic.spi.ILoggingEvent mockEvent = org.mockito.Mockito.mock(ch.qos.logback.classic.spi.ILoggingEvent.class);
        org.mockito.Mockito.when(mockEvent.getFormattedMessage())
                .thenReturn("Processing auth token Bearer a1b2c3d4e5f6g7h8 with password=admin123");

        String masked = converter.convert(mockEvent);

        assertThat(masked).doesNotContain("admin123");
        assertThat(masked).contains("***MASKED***");
        assertThat(masked).contains("***MASKED_TOKEN***");
    }
}
