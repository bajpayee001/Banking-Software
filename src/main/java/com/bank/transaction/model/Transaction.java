package com.bank.transaction.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "TRANSACTION")
public class Transaction implements Persistable<String> {

    @Id
    @Column(name = "transaction_id", length = 64, nullable = false)
    private String transactionId;

    @Transient
    private boolean isNew = true;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "source_account")
    private Account sourceAccount;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "destination_account")
    private Account destinationAccount;

    @Column(name = "amount", precision = 15, scale = 2, nullable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", length = 20, nullable = false)
    private TransactionType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private TransactionStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", length = 30, nullable = false)
    private TransactionChannel channel = TransactionChannel.INTERNET_BANKING;

    @Column(name = "terminal_id", length = 36)
    private String terminalId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public Transaction() {}

    public Transaction(String transactionId, Account sourceAccount, Account destinationAccount,
                       BigDecimal amount, TransactionType type, TransactionStatus status, LocalDateTime createdAt) {
        this(transactionId, sourceAccount, destinationAccount, amount, type, status,
                TransactionChannel.INTERNET_BANKING, null, createdAt);
    }

    public Transaction(String transactionId, Account sourceAccount, Account destinationAccount,
                       BigDecimal amount, TransactionType type, TransactionStatus status,
                       TransactionChannel channel, String terminalId, LocalDateTime createdAt) {
        this.transactionId = transactionId;
        this.sourceAccount = sourceAccount;
        this.destinationAccount = destinationAccount;
        this.amount = amount;
        this.type = type;
        this.status = status;
        this.channel = channel != null ? channel : TransactionChannel.INTERNET_BANKING;
        this.terminalId = terminalId;
        this.createdAt = createdAt;
    }

    public String getTransactionId() { return transactionId; }
    public void setTransactionId(String transactionId) { this.transactionId = transactionId; }

    public Account getSourceAccount() { return sourceAccount; }
    public void setSourceAccount(Account sourceAccount) { this.sourceAccount = sourceAccount; }

    public Account getDestinationAccount() { return destinationAccount; }
    public void setDestinationAccount(Account destinationAccount) { this.destinationAccount = destinationAccount; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public TransactionType getType() { return type; }
    public void setType(TransactionType type) { this.type = type; }

    public TransactionStatus getStatus() { return status; }
    public void setStatus(TransactionStatus status) { this.status = status; }

    public TransactionChannel getChannel() { return channel; }
    public void setChannel(TransactionChannel channel) {
        this.channel = channel != null ? channel : TransactionChannel.INTERNET_BANKING;
    }

    public String getTerminalId() { return terminalId; }
    public void setTerminalId(String terminalId) { this.terminalId = terminalId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    @Override
    @JsonIgnore
    public String getId() {
        return transactionId;
    }

    @Override
    @JsonIgnore
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }
}
