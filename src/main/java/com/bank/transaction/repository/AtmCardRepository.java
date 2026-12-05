package com.bank.transaction.repository;

import com.bank.transaction.model.AtmCard;
import com.bank.transaction.model.AtmCardStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AtmCardRepository extends JpaRepository<AtmCard, String> {

    Optional<AtmCard> findByCardNumber(String cardNumber);

    List<AtmCard> findByAccountAccountId(String accountId);

    List<AtmCard> findByAccountCustomerCustomerId(String customerId);

    List<AtmCard> findByStatus(AtmCardStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM AtmCard c WHERE c.cardNumber = :cardNumber")
    Optional<AtmCard> findWithLockByCardNumber(@Param("cardNumber") String cardNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM AtmCard c WHERE c.cardId = :cardId")
    Optional<AtmCard> findWithLockByCardId(@Param("cardId") String cardId);
}
