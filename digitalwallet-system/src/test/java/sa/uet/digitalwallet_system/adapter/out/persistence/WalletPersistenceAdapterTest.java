package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.WalletJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.WalletMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.WalletRepository;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.WalletNumberCollisionException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WalletPersistenceAdapterTest {

    private final WalletRepository repository = mock(WalletRepository.class);
    private final WalletMapper mapper = mock(WalletMapper.class);
    private final WalletPersistenceAdapter adapter = new WalletPersistenceAdapter(repository, mapper, event -> { });

    @Test
    void mapsWalletNumberUniqueViolationToCollisionException() {
        Wallet wallet = Wallet.builder().walletNumber("100000000001").currency("USD").build();
        WalletJpaEntity entity = new WalletJpaEntity();
        when(mapper.toEntity(wallet)).thenReturn(entity);
        when(repository.saveAndFlush(entity)).thenThrow(duplicateKey("wallets.uq_wallets_number"));

        assertThrows(WalletNumberCollisionException.class, () -> adapter.save(wallet));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wallets.uq_wallets_user_currency", "wallets.uq_wallets_one_default"})
    void mapsCurrencyAndDefaultConstraintViolationsToDuplicateCurrency(String key) {
        Wallet wallet = Wallet.builder().walletNumber("100000000001").currency("USD").build();
        WalletJpaEntity entity = new WalletJpaEntity();
        when(mapper.toEntity(wallet)).thenReturn(entity);
        when(repository.saveAndFlush(entity)).thenThrow(duplicateKey(key));

        DuplicateWalletCurrencyException ex = assertThrows(
                DuplicateWalletCurrencyException.class, () -> adapter.save(wallet));
        assertEquals("Wallet already exists for currency: USD", ex.getMessage());
    }

    @Test
    void rethrowsUnrelatedConstraintViolation() {
        Wallet wallet = Wallet.builder().walletNumber("100000000001").currency("VND").build();
        WalletJpaEntity entity = new WalletJpaEntity();
        when(mapper.toEntity(wallet)).thenReturn(entity);
        DataIntegrityViolationException failure = duplicateKey("users.uq_users_email");
        when(repository.saveAndFlush(entity)).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> adapter.save(wallet)));
    }

    @Test
    void rethrowsNonDuplicateKeySqlError() {
        Wallet wallet = Wallet.builder().walletNumber("100000000001").currency("USD").build();
        WalletJpaEntity entity = new WalletJpaEntity();
        when(mapper.toEntity(wallet)).thenReturn(entity);
        DataIntegrityViolationException failure = new DataIntegrityViolationException("Insert failed",
                new SQLException("Insert failed for key 'wallets.uq_wallets_number'", "23000", 1452));
        when(repository.saveAndFlush(entity)).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class, () -> adapter.save(wallet)));
    }

    private static DataIntegrityViolationException duplicateKey(String key) {
        return new DataIntegrityViolationException("Insert failed",
                new SQLException("Duplicate entry 'fixture' for key '" + key + "'", "23000", 1062));
    }
}
