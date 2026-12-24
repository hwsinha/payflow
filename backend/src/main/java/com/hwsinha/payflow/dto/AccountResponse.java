package com.hwsinha.payflow.dto;

import com.hwsinha.payflow.domain.Account;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AccountResponse(UUID id,
                              String ownerName,
                              String email,
                              String currency,
                              BigDecimal balance,
                              Instant createdAt
) {
    public static AccountResponse from(Account account) {
        return new AccountResponse(
                account.getId(),
                account.getOwnerName(),
                account.getEmail(),
                account.getCurrency(),
                account.getBalance(),
                account.getCreatedAt()
        );
    }
}
