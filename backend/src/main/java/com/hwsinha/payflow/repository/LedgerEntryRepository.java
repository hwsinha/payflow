package com.hwsinha.payflow.repository;

import com.hwsinha.payflow.domain.LedgerEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    Page<LedgerEntry> findByAccountIdOrderByCreatedAtDesc(UUID accountId, Pageable pageable);

    @Query("""
        SELECT COALESCE(SUM(
            CASE WHEN e.entryType = 'CREDIT' THEN e.amount ELSE -e.amount END
        ), 0)
        FROM LedgerEntry e
        WHERE e.account.id = :accountId
        """)
    BigDecimal calculateAuditBalance(@Param("accountId") UUID accountId);
}
