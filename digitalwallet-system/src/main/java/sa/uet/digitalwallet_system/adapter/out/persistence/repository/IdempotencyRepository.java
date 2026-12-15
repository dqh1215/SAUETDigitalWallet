package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.IdempotencyJpaEntity;

import java.time.LocalDateTime;
import java.util.Optional;

public interface IdempotencyRepository extends JpaRepository<IdempotencyJpaEntity, Long> {

    Optional<IdempotencyJpaEntity> findByUserIdAndIdemKey(Long userId, String idemKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE IdempotencyJpaEntity i SET i.transactionId = :txId " +
           "WHERE i.id = :id AND i.transactionId IS NULL")
    int attachTransaction(@Param("id") Long id, @Param("txId") Long transactionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM IdempotencyJpaEntity i " +
           "WHERE i.transactionId IS NOT NULL AND i.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM idempotency_keys " +
                   "WHERE transaction_id IS NOT NULL AND expires_at < :now " +
                   "ORDER BY expires_at LIMIT :limit", nativeQuery = true)
    int deleteExpiredBatch(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
