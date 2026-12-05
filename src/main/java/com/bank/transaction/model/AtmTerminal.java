package com.bank.transaction.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ATM_TERMINAL")
public class AtmTerminal {

    @Id
    @Column(name = "terminal_id", length = 36, nullable = false)
    private String terminalId;

    @Column(name = "location", length = 100, nullable = false)
    private String location;

    @Column(name = "cash_available", precision = 15, scale = 2, nullable = false)
    private BigDecimal cashAvailable;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private AtmTerminalStatus status = AtmTerminalStatus.ONLINE;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public AtmTerminal() {}

    public AtmTerminal(String terminalId, String location, BigDecimal cashAvailable,
                       AtmTerminalStatus status, LocalDateTime updatedAt) {
        this.terminalId = terminalId;
        this.location = location;
        this.cashAvailable = cashAvailable;
        this.status = status;
        this.updatedAt = updatedAt;
    }

    public String getTerminalId() { return terminalId; }
    public void setTerminalId(String terminalId) { this.terminalId = terminalId; }

    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public BigDecimal getCashAvailable() { return cashAvailable; }
    public void setCashAvailable(BigDecimal cashAvailable) { this.cashAvailable = cashAvailable; }

    public AtmTerminalStatus getStatus() { return status; }
    public void setStatus(AtmTerminalStatus status) { this.status = status; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
