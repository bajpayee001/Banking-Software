package com.bank.transaction.repository;

import com.bank.transaction.model.AtmTerminal;
import com.bank.transaction.model.AtmTerminalStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AtmTerminalRepository extends JpaRepository<AtmTerminal, String> {

    List<AtmTerminal> findByStatus(AtmTerminalStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM AtmTerminal t WHERE t.terminalId = :terminalId")
    Optional<AtmTerminal> findWithLockByTerminalId(@Param("terminalId") String terminalId);
}
