package sa.uet.digitalwallet_system.adapter.out.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;

import java.util.List;
import java.util.Optional;

public interface WalletRepository
        extends JpaRepository<WalletJpaEntity, Long> {

    List<WalletJpaEntity> findAllByUserId(Long userId);

    Optional<WalletJpaEntity> findByIdAndUserId(
            Long id, Long userId
    );

    Optional<WalletJpaEntity> findByUserIdAndIsDefaultTrue(
            Long userId
    );

    boolean existsByUserIdAndCurrency(
            Long userId, String currency
    );

    boolean existsByWalletNumber(String walletNumber);

    Optional<WalletJpaEntity> findByWalletNumber(
            String walletNumber
    );
}