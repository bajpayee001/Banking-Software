package com.bank.transaction.config;

import com.bank.transaction.repository.AtmCardRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Initializes BCrypt-hashed demo ATM PINs ("1234") for seeded demo cards on startup,
 * matching the pattern used for seeded portal credentials in AuthService.
 */
@Component
public class AtmDataInitializer {

    private static final List<String> SEEDED_CARD_IDS = List.of(
            "CARD-1001", "CARD-1002", "CARD-2001", "CARD-2004"
    );

    private final AtmCardRepository atmCardRepository;
    private final PasswordEncoder passwordEncoder;

    public AtmDataInitializer(AtmCardRepository atmCardRepository, PasswordEncoder passwordEncoder) {
        this.atmCardRepository = atmCardRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @PostConstruct
    public void initDemoCardPins() {
        String encodedDemoPin = passwordEncoder.encode("1234");
        for (String cardId : SEEDED_CARD_IDS) {
            atmCardRepository.findById(cardId).ifPresent(card -> {
                card.setPinHash(encodedDemoPin);
                atmCardRepository.save(card);
            });
        }
    }
}
