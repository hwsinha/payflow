package com.hwsinha.payflow.controller;

import com.hwsinha.payflow.domain.Account;
import com.hwsinha.payflow.dto.AccountResponse;
import com.hwsinha.payflow.dto.CreateAccountRequest;
import com.hwsinha.payflow.dto.LedgerEntryResponse;
import com.hwsinha.payflow.service.LedgerService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final LedgerService ledgerService;

    @PostMapping
    public ResponseEntity<AccountResponse> createAccount(@Valid @RequestBody CreateAccountRequest request) {
        Account created = ledgerService.createAccount(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(AccountResponse.from(created));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AccountResponse> getAccount(@PathVariable UUID id) {
        return ResponseEntity.ok(ledgerService.getAccount(id));
    }

    @GetMapping("/{id}/entries")
    public ResponseEntity<Page<LedgerEntryResponse>> getStatement(
            @PathVariable UUID id,
            @PageableDefault(size = 20) Pageable pageable) {
        return ResponseEntity.ok(ledgerService.getAccountStatement(id, pageable));
    }
}