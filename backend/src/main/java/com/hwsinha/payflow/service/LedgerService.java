package com.hwsinha.payflow.service;

import com.hwsinha.payflow.domain.*;
import com.hwsinha.payflow.dto.*;
import com.hwsinha.payflow.repository.AccountRepository;
import com.hwsinha.payflow.repository.LedgerEntryRepository;
import com.hwsinha.payflow.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class LedgerService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    @Transactional
    public Account createAccount(CreateAccountRequest request) {
        if (accountRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("Account already exists for email: " + request.email());
        }
        Account account = new Account(
                request.ownerName(),
                request.email(),
                request.currency().toUpperCase()
        );
        return accountRepository.save(account);
    }

    @Transactional
    public TransactionResponse deposit(String idempotencyKey, DepositRequest request) {
        var existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return TransactionResponse.from(existing.get());
        }

        Account account = accountRepository.findByIdForUpdate(request.accountId())
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + request.accountId()));

        Transaction tx = transactionRepository.save(
                new Transaction(idempotencyKey, TransactionType.DEPOSIT, request.description())
        );

        account.credit(request.amount());
        ledgerEntryRepository.save(new LedgerEntry(tx, account, EntryType.CREDIT, request.amount()));

        tx.markCompleted();
        return TransactionResponse.from(tx);
    }

    @Transactional
    public TransactionResponse transfer(String idempotencyKey, TransferRequest request) {
        var existing = transactionRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return TransactionResponse.from(existing.get());
        }
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw new IllegalArgumentException("Self-Transfer is prohibited");
        }
        validatePositive(request.amount());
        UUID firstId = request.fromAccountId().compareTo(request.toAccountId()) < 0
                ? request.fromAccountId()
                : request.toAccountId();
        UUID secondId = request.fromAccountId().compareTo(request.toAccountId()) < 0
                ? request.toAccountId()
                : request.fromAccountId();

        Account firstLocked = accountRepository.findByIdForUpdate(firstId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + firstId));
        Account secondLocked = accountRepository.findByIdForUpdate(secondId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + secondId));

        Account fromAccount = firstLocked.getId().equals(request.fromAccountId()) ? firstLocked : secondLocked;
        Account toAccount = firstLocked.getId().equals(request.toAccountId()) ? firstLocked : secondLocked;

        if (!fromAccount.getCurrency().equals(toAccount.getCurrency())) {
            throw new IllegalArgumentException("Cross currency transfers are not supported");
        }
        Transaction tx = transactionRepository.save(
                new Transaction(idempotencyKey, TransactionType.TRANSFER, request.description())
        );
        fromAccount.debit(request.amount());
        toAccount.credit(request.amount());
        ledgerEntryRepository.save(new LedgerEntry(tx, fromAccount, EntryType.DEBIT, request.amount()));
        ledgerEntryRepository.save(new LedgerEntry(tx, toAccount, EntryType.CREDIT, request.amount()));
        tx.markCompleted();
        return TransactionResponse.from(tx);
    }

    @Transactional(readOnly = true)
    public AccountResponse getAccount(UUID accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        return AccountResponse.from(account);
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntryResponse> getAccountStatement(UUID accountId, Pageable pageable) {
        if (!accountRepository.existsById(accountId)) {
            throw new IllegalArgumentException("Account not found: " + accountId);
        }
        return ledgerEntryRepository.findByAccountIdOrderByCreatedAtDesc(accountId, pageable)
                .map(LedgerEntryResponse::from);
    }

    private void validatePositive(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }
    }

}