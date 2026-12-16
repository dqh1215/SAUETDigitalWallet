package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.springframework.context.ApplicationEventPublisher;
import sa.uet.digitalwallet_system.adapter.out.persistence.event.WalletChangedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.WalletMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.WalletRepository;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.WalletNumberCollisionException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class WalletPersistenceAdapter
        implements LoadWalletPort, SaveWalletPort {

    private final WalletRepository walletRepository;
    private final WalletMapper walletMapper;
    private final ApplicationEventPublisher events;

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

        try {
            WalletJpaEntity saved = wallet.getId() == null
                    ? walletRepository.saveAndFlush(entity)
                    : walletRepository.save(entity);

            Wallet result = walletMapper.toDomain(saved);
            events.publishEvent(new WalletChangedEvent(result.getId(), result.getUserId()));
            return result;
        } catch (DataIntegrityViolationException ex) {
            if (violatesUniqueKey(ex, "uq_wallets_user_currency")
                    || violatesUniqueKey(ex, "uq_wallets_one_default")) {
                throw new DuplicateWalletCurrencyException(wallet.getCurrency(), ex);
            }
            if (violatesUniqueKey(ex, "uq_wallets_number")) {
                throw new WalletNumberCollisionException(wallet.getWalletNumber(), ex);
            }
            throw ex;
        }
    }

    static boolean violatesUniqueKey(Throwable failure, String key) {
        Pattern pattern = Pattern.compile(
                "(?i)for key ['`\"](?:[\\w]+\\.)*"
                        + Pattern.quote(key)
                        + "['`\"]"
        );

        for (Throwable cause = failure;
             cause != null;
             cause = cause.getCause()) {

            if (cause instanceof SQLException sql
                    && sql.getErrorCode() == 1062
                    && sql.getMessage() != null
                    && pattern.matcher(sql.getMessage()).find()) {
                return true;
            }
        }
        return false;
    }
}