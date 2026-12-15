package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;

import java.time.LocalDateTime;

/** Repository riêng cho cập nhật số dư, tách khỏi WalletRepository (thuộc P1) để tránh conflict. */
public interface WalletBalanceRepository extends JpaRepository<WalletJpaEntity, Long> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WalletJpaEntity w SET w.balance = w.balance - :amt, " +
           "w.version = w.version + 1, w.updatedAt = :now " +
           "WHERE w.id = :id AND w.status = 'ACTIVE' AND w.balance >= :amt")
    int debit(@Param("id") Long id, @Param("amt") long amount, @Param("now") LocalDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WalletJpaEntity w SET w.balance = w.balance + :amt, " +
           "w.version = w.version + 1, w.updatedAt = :now " +
           "WHERE w.id = :id AND w.status = 'ACTIVE' AND w.balance <= :maxAllowed")
    int credit(@Param("id") Long id, @Param("amt") long amount,
               @Param("now") LocalDateTime now, @Param("maxAllowed") long maxAllowed);
}
