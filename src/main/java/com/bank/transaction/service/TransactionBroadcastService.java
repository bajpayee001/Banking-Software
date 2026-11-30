package com.bank.transaction.service;

import com.bank.transaction.dto.TransactionBroadcastEvent;
import com.bank.transaction.dto.TransactionResponse;
import com.bank.transaction.model.FailedTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class TransactionBroadcastService {

    private static final Logger log = LoggerFactory.getLogger(TransactionBroadcastService.class);

    private final SimpMessagingTemplate messagingTemplate;

    public static final String TOPIC_TRANSACTIONS = "/topic/transactions";
    public static final String TOPIC_ACCOUNTS_PREFIX = "/topic/accounts/";

    public TransactionBroadcastService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Broadcasts a successfully committed financial transaction to all subscribed WebSocket clients.
     */
    public void broadcastCommitted(TransactionResponse response, String txnType) {
        if (response == null) return;
        try {
            TransactionBroadcastEvent event = new TransactionBroadcastEvent(
                    "COMMITTED",
                    response.transactionId(),
                    response.sourceAccount(),
                    response.destinationAccount(),
                    response.amount(),
                    txnType,
                    response.remainingSourceBalance(),
                    response.remainingDestinationBalance(),
                    "SUCCESS",
                    null,
                    LocalDateTime.now()
            );

            // Broadcast to the global real-time transaction feed
            messagingTemplate.convertAndSend(TOPIC_TRANSACTIONS, event);

            // Broadcast targeted events to specific account topics
            if (response.sourceAccount() != null) {
                messagingTemplate.convertAndSend(TOPIC_ACCOUNTS_PREFIX + response.sourceAccount(), event);
            }
            if (response.destinationAccount() != null) {
                messagingTemplate.convertAndSend(TOPIC_ACCOUNTS_PREFIX + response.destinationAccount(), event);
            }

            log.info("[WS-BROADCAST] Dispatched event for txnId={} to {}", response.transactionId(), TOPIC_TRANSACTIONS);
        } catch (Exception ex) {
            log.error("[WS-BROADCAST-ERROR] Failed to broadcast transaction {}: {}", response.transactionId(), ex.getMessage());
        }
    }

    /**
     * Broadcasts a failed transaction event to monitoring dashboard clients.
     */
    public void broadcastFailed(FailedTransaction failure) {
        if (failure == null) return;
        try {
            TransactionBroadcastEvent event = new TransactionBroadcastEvent(
                    "FAILED",
                    failure.getTransactionId(),
                    null,
                    null,
                    null,
                    failure.getErrorCategory(),
                    null,
                    null,
                    "FAILED",
                    failure.getFailureReason(),
                    failure.getFailedAt() != null ? failure.getFailedAt() : LocalDateTime.now()
            );

            messagingTemplate.convertAndSend(TOPIC_TRANSACTIONS, event);
            log.warn("[WS-BROADCAST-FAIL] Dispatched failure event for txnId={}", failure.getTransactionId());
        } catch (Exception ex) {
            log.error("[WS-BROADCAST-ERROR] Failed to broadcast failure {}: {}", failure.getTransactionId(), ex.getMessage());
        }
    }
}
