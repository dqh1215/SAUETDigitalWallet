package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.TransactionJpaEntity;

import java.time.LocalDateTime;
import java.util.List;

public interface TransactionRepository extends JpaRepository<TransactionJpaEntity, Long> {

    @Query("""
            SELECT t FROM TransactionJpaEntity t
            WHERE t.sourceWalletId = :walletId OR t.targetWalletId = :walletId
            ORDER BY t.createdAt DESC
            """)
    List<TransactionJpaEntity> findByWalletId(@Param("walletId") Long walletId);

    /**
     * Keyset page of a wallet's history, newest first. Each UNION branch is served by its own
     * index (idx_tx_source_created / idx_tx_target_created) and stops after :limit rows,
     * instead of an OR filter that forces a scan + filesort over the whole history.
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
