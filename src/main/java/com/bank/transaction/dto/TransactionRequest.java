package com.bank.transaction.dto;

import com.bank.transaction.model.TransactionChannel;
import com.bank.transaction.model.TransactionType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public class TransactionRequest {

    @NotBlank(message = "transactionId is required")
    private String transactionId;

    private String sourceAccount;

    private String destinationAccount;

    @NotNull(message = "amount is required")
    @DecimalMin(value = "0.01", message = "amount must be greater than zero")
    private BigDecimal amount;

    @NotNull(message = "type is required (DEPOSIT, WITHDRAWAL, TRANSFER)")
    private TransactionType type;

    private TransactionChannel channel = TransactionChannel.INTERNET_BANKING;

    private String terminalId;

    public TransactionRequest() {}

    public TransactionRequest(String transactionId, String sourceAccount, String destinationAccount,
                              BigDecimal amount, TransactionType type) {
        this(transactionId, sourceAccount, destinationAccount, amount, type,
                TransactionChannel.INTERNET_BANKING, null);
    }

    public TransactionRequest(String transactionId, String sourceAccount, String destinationAccount,
                              BigDecimal amount, TransactionType type,
                              TransactionChannel channel, String terminalId) {
        this.transactionId = transactionId;
        this.sourceAccount = sourceAccount;
        this.destinationAccount = destinationAccount;
        this.amount = amount;
        this.type = type;
        this.channel = channel != null ? channel : TransactionChannel.INTERNET_BANKING;
        this.terminalId = terminalId;
    }

    public String getTransactionId() { return transactionId; }
    public void setTransactionId(String transactionId) { this.transactionId = transactionId; }

    public String getSourceAccount() { return sourceAccount; }
    public void setSourceAccount(String sourceAccount) { this.sourceAccount = sourceAccount; }

    public String getDestinationAccount() { return destinationAccount; }
    public void setDestinationAccount(String destinationAccount) { this.destinationAccount = destinationAccount; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public TransactionType getType() { return type; }
    public void setType(TransactionType type) { this.type = type; }

    public TransactionChannel getChannel() {
        return channel != null ? channel : TransactionChannel.INTERNET_BANKING;
    }
    public void setChannel(TransactionChannel channel) {
        this.channel = channel != null ? channel : TransactionChannel.INTERNET_BANKING;
    }

    public String getTerminalId() { return terminalId; }
    public void setTerminalId(String terminalId) { this.terminalId = terminalId; }
}
