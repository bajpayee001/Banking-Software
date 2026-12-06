package com.bank.transaction.config;

import com.bank.transaction.repository.AtmCardRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Initializes BCrypt-hashed demo ATM PINs ("1234") for seeded demo cards on startup,
 * matching the pattern used for seeded portal credentials in AuthService.
 */
@Component
public class AtmDataInitializer {

    private static final String SEED_PIN_PLACEHOLDER = "$2a$10$7R9rGgM6Zp.cO6.a1k7Fze8q4hQeGZbvXmD4M3u9zC2zX5L4uT.3W";

    private final AtmCardRepository atmCardRepository;
    private final PasswordEncoder passwordEncoder;

    public AtmDataInitializer(AtmCardRepository atmCardRepository, PasswordEncoder passwordEncoder) {
        this.atmCardRepository = atmCardRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @PostConstruct
    public void initDemoCardPins() {
        String encodedDemoPin = passwordEncoder.encode("1234");
        atmCardRepository.findAll().forEach(card -> {
            if (SEED_PIN_PLACEHOLDER.equals(card.getPinHash())) {
                card.setPinHash(encodedDemoPin);
                atmCardRepository.save(card);
            }
        });
    }
}
