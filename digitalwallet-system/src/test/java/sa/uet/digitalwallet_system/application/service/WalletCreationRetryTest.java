package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletCommand;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

class WalletCreationRetryTest {
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final WalletCreationRetry retry = new WalletCreationRetry(manager);

    @BeforeEach
    void startNewTransactionForEachAttempt() {
        when(manager.getTransaction(argThat(definition ->
                definition.getPropagationBehavior() == PROPAGATION_REQUIRES_NEW)))
                .thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    @Test
    void retriesWithNewWalletNumberAndNewTransactionAfterCollision() {
        LoadWalletPort loadWallets = mock(LoadWalletPort.class);
        SaveWalletPort saveWallet = mock(SaveWalletPort.class);
        WalletNumberGenerator generator = mock(WalletNumberGenerator.class);
        WalletService service = new WalletService(loadWallets, saveWallet, generator, retry);
        when(loadWallets.loadDefaultByUserId(1L)).thenReturn(Optional.of(Wallet.builder()
                .id(4L).currency("VND").isDefault(true).build()));
        when(generator.generate()).thenReturn("100000000001", "100000000002");
        when(saveWallet.save(argThat(wallet -> wallet.getWalletNumber().equals("100000000001"))))
                .thenThrow(duplicateKey("wallets.uq_wallets_number"));
        doAnswer(invocation -> invocation.<Wallet>getArgument(0).withId(5L))
                .when(saveWallet).save(argThat(wallet -> wallet.getWalletNumber().equals("100000000002")));

        Wallet result = service.createWallet(new CreateWalletCommand(1L, "USD"));

        assertEquals("100000000002", result.getWalletNumber());
        assertEquals(5L, result.getId());
        var transactionOrder = inOrder(manager);
        transactionOrder.verify(manager).getTransaction(any());
        var rolledBack = org.mockito.ArgumentCaptor.forClass(SimpleTransactionStatus.class);
        var committed = org.mockito.ArgumentCaptor.forClass(SimpleTransactionStatus.class);
        transactionOrder.verify(manager).rollback(rolledBack.capture());
        transactionOrder.verify(manager).getTransaction(any());
        transactionOrder.verify(manager).commit(committed.capture());
        assertNotSame(rolledBack.getValue(), committed.getValue());
    }

    @Test
    void stopsAfterThreeWalletNumberCollisions() {
        DataIntegrityViolationException failure = duplicateKey("uq_wallets_number");

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> retry.execute("USD", failingOperation(failure))));
        verify(manager, times(3)).rollback(any());
        verify(manager, never()).commit(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"wallets.uq_wallets_user_currency", "wallets.uq_wallets_one_default"})
    void translatesCurrencyConstraintViolationWithoutRetry(String key) {
        var exception = assertThrows(DuplicateWalletCurrencyException.class,
                () -> retry.execute("VND", failingOperation(duplicateKey(key))));

        assertEquals("Wallet already exists for currency: VND", exception.getMessage());
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
    }

    @Test
    void propagatesUnrelatedConstraintViolationWithoutRetry() {
        DataIntegrityViolationException failure = duplicateKey("users.uq_users_email");

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> retry.execute("VND", failingOperation(failure))));
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
    }

    @Test
    void doesNotRetryWhenSqlErrorIsNotADuplicateKey() {
        var failure = new DataIntegrityViolationException("Insert failed",
                new SQLException("Insert failed for key 'wallets.uq_wallets_number'", "23000", 1452));

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> retry.execute("USD", failingOperation(failure))));
        verify(manager).getTransaction(any());
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
    }

    private static DataIntegrityViolationException duplicateKey(String key) {
        return new DataIntegrityViolationException("Insert failed",
                new SQLException("Duplicate entry 'fixture' for key '" + key + "'", "23000", 1062));
    }

    private static Supplier<Wallet> failingOperation(RuntimeException failure) {
        return () -> { throw failure; };
    }
}
