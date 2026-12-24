package com.hwsinha.payflow.dto;

import com.hwsinha.payflow.domain.Transaction;
import com.hwsinha.payflow.domain.TransactionStatus;
import com.hwsinha.payflow.domain.TransactionType;

import java.time.Instant;
import java.util.UUID;

public record TransactionResponse(
        UUID id,
        String idempotencyKey,
        TransactionType type,
        TransactionStatus status,
        String description,
        Instant createdAt
) {
    public static TransactionResponse from(Transaction tx) {
        return new TransactionResponse(
                tx.getId(),
                tx.getIdempotencyKey(),
                tx.getType(),
                tx.getStatus(),
                tx.getDescription(),
                tx.getCreatedAt()
        );
    }
}
