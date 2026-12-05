package com.bank.transaction.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ATM_CARD")
public class AtmCard {

    @Id
    @Column(name = "card_id", length = 36, nullable = false)
    private String cardId;

    @Column(name = "card_number", length = 24, nullable = false, unique = true)
    private String cardNumber;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @JsonIgnore
    @Column(name = "pin_hash", length = 255, nullable = false)
    private String pinHash;

    @Column(name = "per_txn_limit", precision = 15, scale = 2, nullable = false)
    private BigDecimal perTxnLimit = new BigDecimal("20000.00");

    @Column(name = "daily_limit", precision = 15, scale = 2, nullable = false)
    private BigDecimal dailyLimit = new BigDecimal("40000.00");

    @Column(name = "failed_pin_attempts", nullable = false)
    private int failedPinAttempts = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private AtmCardStatus status = AtmCardStatus.ACTIVE;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public AtmCard() {}

    public AtmCard(String cardId, String cardNumber, Account account, String pinHash,
                   BigDecimal perTxnLimit, BigDecimal dailyLimit, int failedPinAttempts,
                   AtmCardStatus status, LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.cardId = cardId;
        this.cardNumber = cardNumber;
        this.account = account;
        this.pinHash = pinHash;
        this.perTxnLimit = perTxnLimit;
        this.dailyLimit = dailyLimit;
        this.failedPinAttempts = failedPinAttempts;
        this.status = status;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String getCardId() { return cardId; }
    public void setCardId(String cardId) { this.cardId = cardId; }

    public String getCardNumber() { return cardNumber; }
    public void setCardNumber(String cardNumber) { this.cardNumber = cardNumber; }

    public Account getAccount() { return account; }
    public void setAccount(Account account) { this.account = account; }

    public String getPinHash() { return pinHash; }
    public void setPinHash(String pinHash) { this.pinHash = pinHash; }

    public BigDecimal getPerTxnLimit() { return perTxnLimit; }
    public void setPerTxnLimit(BigDecimal perTxnLimit) { this.perTxnLimit = perTxnLimit; }

    public BigDecimal getDailyLimit() { return dailyLimit; }
    public void setDailyLimit(BigDecimal dailyLimit) { this.dailyLimit = dailyLimit; }

    public int getFailedPinAttempts() { return failedPinAttempts; }
    public void setFailedPinAttempts(int failedPinAttempts) { this.failedPinAttempts = failedPinAttempts; }

    public AtmCardStatus getStatus() { return status; }
    public void setStatus(AtmCardStatus status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
