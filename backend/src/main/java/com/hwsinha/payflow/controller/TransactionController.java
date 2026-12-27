package com.hwsinha.payflow.controller;

import com.hwsinha.payflow.dto.DepositRequest;
import com.hwsinha.payflow.dto.TransactionResponse;
import com.hwsinha.payflow.dto.TransferRequest;
import com.hwsinha.payflow.service.IdempotencyService;
import com.hwsinha.payflow.service.LedgerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/transactions")
@RequiredArgsConstructor
@Validated
public class TransactionController {
    private final LedgerService ledgerService;
    private final IdempotencyService idempotencyService;

    @PostMapping("/transfer")
    public ResponseEntity<TransactionResponse> transfer(
            @RequestHeader("Idempotency-Key") @NotBlank String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        var cached = idempotencyService.getCachedResponse(idempotencyKey);
        if (cached.isPresent()) {
            return ResponseEntity.ok(cached.get());
        }
        if (!idempotencyService.acquireLock(idempotencyKey)) {
            throw new IllegalStateException("Request already in progress for Idempotency-Key: " + idempotencyKey);
        }
        try {
            TransactionResponse response = ledgerService.transfer(idempotencyKey, request);
            idempotencyService.saveResponse(idempotencyKey, response);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (RuntimeException ex) {
            idempotencyService.releaseLock(idempotencyKey);
            throw ex;
        }
    }

    @PostMapping("/deposit")
    public ResponseEntity<TransactionResponse> deposit(
            @RequestHeader("Idempotency-Key") @NotBlank String idempotencyKey,
            @Valid @RequestBody DepositRequest request) {
        var cached = idempotencyService.getCachedResponse(idempotencyKey);
        if (cached.isPresent()) {
            return ResponseEntity.ok(cached.get());
        }
        if (!idempotencyService.acquireLock(idempotencyKey)) {
            throw new IllegalStateException("Request already in progress for Idempotency-Key: " + idempotencyKey);
        }
        try{
        TransactionResponse response = ledgerService.deposit(idempotencyKey, request);
        idempotencyService.saveResponse(idempotencyKey, response);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (RuntimeException ex) {
            idempotencyService.releaseLock(idempotencyKey);
            throw ex;
        }
    }
}