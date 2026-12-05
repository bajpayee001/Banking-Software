package com.bank.transaction.controller;

import com.bank.transaction.dto.atm.*;
import com.bank.transaction.model.AtmTerminal;
import com.bank.transaction.service.AtmService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/atm")
@CrossOrigin(origins = "*")
public class AtmController {

    private final AtmService atmService;

    public AtmController(AtmService atmService) {
        this.atmService = atmService;
    }

    @GetMapping("/cards")
    public ResponseEntity<List<AtmCardSummaryDTO>> getCards(@AuthenticationPrincipal UserDetails userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).build();
        }
        boolean isAdmin = userDetails.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        return ResponseEntity.ok(atmService.getCardsForUser(userDetails.getUsername(), isAdmin));
    }

    @GetMapping("/terminals")
    public ResponseEntity<List<AtmTerminal>> getTerminals() {
        return ResponseEntity.ok(atmService.getAllTerminals());
    }

    @PostMapping("/withdraw")
    public ResponseEntity<AtmOperationResponse> withdraw(@Valid @RequestBody AtmWithdrawRequest request) {
        return ResponseEntity.ok(atmService.withdraw(request));
    }

    @PostMapping("/deposit")
    public ResponseEntity<AtmOperationResponse> deposit(@Valid @RequestBody AtmDepositRequest request) {
        return ResponseEntity.ok(atmService.deposit(request));
    }

    @PostMapping("/balance-inquiry")
    public ResponseEntity<AtmOperationResponse> balanceInquiry(@Valid @RequestBody AtmBalanceRequest request) {
        return ResponseEntity.ok(atmService.balanceInquiry(request));
    }

    @PostMapping("/pin-change")
    public ResponseEntity<Map<String, String>> changePin(@Valid @RequestBody AtmPinChangeRequest request) {
        String message = atmService.changePin(request);
        return ResponseEntity.ok(Map.of("status", "SUCCESS", "message", message));
    }
}
