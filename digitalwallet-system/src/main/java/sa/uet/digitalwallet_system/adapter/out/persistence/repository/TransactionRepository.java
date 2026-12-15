package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.TransactionJpaEntity;

import java.time.LocalDateTime;
import java.util.List;

public interface TransactionRepository extends JpaRepository<TransactionJpaEntity, Long> {

    /**
     * Keyset page of a wallet's history, newest first. Each UNION branch uses a row-constructor
     * range seek on its own index (idx_tx_source_created / idx_tx_target_created) on MySQL 8.4
     * and stops after :limit rows, avoiding an OR filter that forces a scan + filesort.
     */
    @Query(value = """
            SELECT * FROM (
              (SELECT * FROM transactions
                 WHERE source_wallet_id = :walletId
                   AND (created_at, id) < (:createdAt, :id)
                 ORDER BY created_at DESC, id DESC LIMIT :limit)
              UNION ALL
              (SELECT * FROM transactions
                 WHERE target_wallet_id = :walletId
                   AND (created_at, id) < (:createdAt, :id)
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
