package com.bank.transaction.repository;

import com.bank.transaction.model.Transaction;
import com.bank.transaction.model.TransactionChannel;
import com.bank.transaction.model.TransactionStatus;
import com.bank.transaction.model.TransactionType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, String> {

    @Query("SELECT t FROM Transaction t WHERE t.sourceAccount.accountId = :accountId OR t.destinationAccount.accountId = :accountId ORDER BY t.createdAt DESC")
    List<Transaction> findRecentByAccount(@Param("accountId") String accountId, Pageable pageable);

    @Query("SELECT COUNT(t) FROM Transaction t WHERE t.sourceAccount.accountId = :accountId AND t.createdAt > :since")
    long countRecentSourceTransactions(@Param("accountId") String accountId, @Param("since") LocalDateTime since);

    @Query("SELECT COUNT(t) FROM Transaction t WHERE t.destinationAccount.accountId = :accountId AND t.createdAt > :since")
    long countRecentDestinationTransactions(@Param("accountId") String accountId, @Param("since") LocalDateTime since);

    @Query("SELECT t FROM Transaction t WHERE t.sourceAccount.customer.customerId = :customerId OR t.destinationAccount.customer.customerId = :customerId ORDER BY t.createdAt DESC")
    List<Transaction> findRecentByCustomer(@Param("customerId") String customerId, Pageable pageable);

    @Query("SELECT t FROM Transaction t WHERE t.sourceAccount.customer.customerId = :customerId OR t.destinationAccount.customer.customerId = :customerId ORDER BY t.createdAt DESC")
    List<Transaction> findAllByCustomerId(@Param("customerId") String customerId);

    @Query("SELECT t FROM Transaction t ORDER BY t.createdAt DESC")
    List<Transaction> findTopRecent(Pageable pageable);

    long countByStatus(TransactionStatus status);

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t WHERE t.status = :status")
    java.math.BigDecimal sumAmountByStatus(@Param("status") TransactionStatus status);

    @Query("SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t " +
            "WHERE t.sourceAccount.accountId = :accountId " +
            "AND t.channel = :channel " +
            "AND t.type = :type " +
            "AND t.status = :status " +
            "AND t.createdAt >= :since")
    java.math.BigDecimal sumAmountSinceByAccountAndChannel(
            @Param("accountId") String accountId,
            @Param("channel") TransactionChannel channel,
            @Param("type") TransactionType type,
            @Param("status") TransactionStatus status,
            @Param("since") LocalDateTime since);

    List<Transaction> findByCreatedAtBetween(LocalDateTime start, LocalDateTime end);
}
