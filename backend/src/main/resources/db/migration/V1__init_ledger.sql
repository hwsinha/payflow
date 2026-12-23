CREATE TABLE accounts (
                          id UUID PRIMARY KEY,
                          owner_name VARCHAR(120) NOT NULL,
                          email VARCHAR(180) NOT NULL UNIQUE,
                          currency VARCHAR(3) NOT NULL DEFAULT 'INR',
                          balance NUMERIC(19, 4) NOT NULL DEFAULT 0.0000,
                          version BIGINT NOT NULL DEFAULT 0,
                          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                          CONSTRAINT chk_accounts_balance_non_negative CHECK (balance >= 0)
);

CREATE TABLE transactions (
                              id UUID PRIMARY KEY,
                              idempotency_key VARCHAR(100) NOT NULL UNIQUE,
                              type VARCHAR(30) NOT NULL,
                              status VARCHAR(20) NOT NULL,
                              description VARCHAR(255),
                              created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE ledger_entries (
                                id UUID PRIMARY KEY,
                                transaction_id UUID NOT NULL REFERENCES transactions(id),
                                account_id UUID NOT NULL REFERENCES accounts(id),
                                entry_type VARCHAR(10) NOT NULL,
                                amount NUMERIC(19, 4) NOT NULL,
                                created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                                CONSTRAINT chk_ledger_entry_type CHECK (entry_type IN ('DEBIT', 'CREDIT')),
                                CONSTRAINT chk_ledger_amount_positive CHECK (amount > 0)
);

CREATE INDEX idx_ledger_entries_account_id ON ledger_entries(account_id);
CREATE INDEX idx_ledger_entries_transaction_id ON ledger_entries(transaction_id);