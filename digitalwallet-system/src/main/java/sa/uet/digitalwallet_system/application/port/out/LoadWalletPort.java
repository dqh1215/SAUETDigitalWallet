package sa.uet.digitalwallet_system.application.port.out;

import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;
import java.util.Optional;

public interface LoadWalletPort {

    Optional<Wallet> loadByUserId(Long userId);

    List<Wallet> loadAllByUserId(Long userId);

    Optional<Wallet> loadByIdAndUserId(
            Long id, Long userId
    );

    Optional<Wallet> loadDefaultByUserId(Long userId);

    boolean existsByUserIdAndCurrency(
            Long userId, String currency
    );

    boolean existsByWalletNumber(String walletNumber);

    Optional<Wallet> loadByWalletNumber(String walletNumber);

    Optional<Wallet> loadById(Long id);
}