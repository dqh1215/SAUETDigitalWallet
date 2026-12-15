package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletCommand;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.WalletNumberCollisionException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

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
                .thenThrow(new WalletNumberCollisionException("100000000001", null));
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
        WalletNumberCollisionException failure = new WalletNumberCollisionException("100000000001", null);

        assertSame(failure, assertThrows(WalletNumberCollisionException.class,
                () -> retry.execute("USD", failingOperation(failure))));
        verify(manager, times(3)).rollback(any());
        verify(manager, never()).commit(any());
    }

    @Test
    void propagatesDuplicateCurrencyWithoutRetry() {
        var exception = assertThrows(DuplicateWalletCurrencyException.class,
                () -> retry.execute("VND", failingOperation(new DuplicateWalletCurrencyException("VND"))));

        assertEquals("Wallet already exists for currency: VND", exception.getMessage());
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
    }

    @Test
    void propagatesUnrelatedExceptionWithoutRetry() {
        IllegalStateException failure = new IllegalStateException("unexpected");

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> retry.execute("VND", failingOperation(failure))));
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
    }

    private static Supplier<Wallet> failingOperation(RuntimeException failure) {
        return () -> { throw failure; };
    }
}
