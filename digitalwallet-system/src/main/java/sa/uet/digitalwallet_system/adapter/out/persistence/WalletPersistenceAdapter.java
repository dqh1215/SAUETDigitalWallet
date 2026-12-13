package sa.uet.digitalwallet_system.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.WalletMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.WalletRepository;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class WalletPersistenceAdapter
        implements LoadWalletPort, SaveWalletPort {

    private final WalletRepository walletRepository;
    private final WalletMapper walletMapper;

    @Override
    public Optional<Wallet> loadByUserId(Long userId) {
        return loadDefaultByUserId(userId);
    }

    @Override
    public List<Wallet> loadAllByUserId(Long userId) {
        return walletRepository.findAllByUserId(userId)
                .stream()
                .map(walletMapper::toDomain)
                .toList();
    }

    @Override
    public Optional<Wallet> loadByIdAndUserId(
            Long id, Long userId) {

        return walletRepository.findByIdAndUserId(id, userId)
                .map(walletMapper::toDomain);
    }

    @Override
    public Optional<Wallet> loadDefaultByUserId(Long userId) {
        return walletRepository
                .findByUserIdAndIsDefaultTrue(userId)
                .map(walletMapper::toDomain);
    }

    @Override
    public boolean existsByUserIdAndCurrency(
            Long userId, String currency) {

        return walletRepository
                .existsByUserIdAndCurrency(userId, currency);
    }

    @Override
    public boolean existsByWalletNumber(String walletNumber) {
        return walletRepository.existsByWalletNumber(walletNumber);
    }

    @Override
    public Optional<Wallet> loadByWalletNumber(String walletNumber) {
        return walletRepository.findByWalletNumber(walletNumber)
                .map(walletMapper::toDomain);
    }

    @Override
    public Optional<Wallet> loadById(Long id) {
        return walletRepository.findById(id)
                .map(walletMapper::toDomain);
    }

    @Override
    public Wallet save(Wallet wallet) {
        WalletJpaEntity entity = walletMapper.toEntity(wallet);

        WalletJpaEntity saved = wallet.getId() == null
                ? walletRepository.saveAndFlush(entity)
                : walletRepository.save(entity);

        return walletMapper.toDomain(saved);
    }
}