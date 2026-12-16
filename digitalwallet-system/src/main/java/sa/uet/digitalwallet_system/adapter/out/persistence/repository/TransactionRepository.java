package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.TransactionJpaEntity;

import java.time.LocalDateTime;
import java.util.List;

public interface TransactionRepository extends JpaRepository<TransactionJpaEntity, Long> {

    /**
     * Keyset page of a wallet's history, newest first. Each UNION branch range-scans its own index
     * (idx_tx_source_created / idx_tx_target_created) backward and stops after :limit rows, so a
     * deep page costs the same as the first one. The cursor is spelled out as
     * {@code created_at < x OR (created_at = x AND id < y)} because MySQL does not turn a row
     * constructor {@code (created_at, id) < (x, y)} into an index range: it would read and discard
     * every newer row of the wallet first.
     */
    @Query(value = """
            SELECT * FROM (
              (SELECT * FROM transactions
                 WHERE source_wallet_id = :walletId
                   AND (created_at < :createdAt OR (created_at = :createdAt AND id < :id))
                 ORDER BY created_at DESC, id DESC LIMIT :limit)
              UNION ALL
              (SELECT * FROM transactions
                 WHERE target_wallet_id = :walletId
                   AND (created_at < :createdAt OR (created_at = :createdAt AND id < :id))
                 ORDER BY created_at DESC, id DESC LIMIT :limit)
            ) page
            ORDER BY created_at DESC, id DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<TransactionJpaEntity> findPageByWalletId(@Param("walletId") Long walletId,
                                                  @Param("createdAt") LocalDateTime createdAt,
                                                  @Param("id") Long id,
                                                  @Param("limit") int limit);
}
