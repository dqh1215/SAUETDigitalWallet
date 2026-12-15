package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sa.uet.digitalwallet_system.application.port.in.TopupCommand;
import sa.uet.digitalwallet_system.application.port.in.TransferCommand;
import sa.uet.digitalwallet_system.application.port.in.WithdrawCommand;
import sa.uet.digitalwallet_system.application.port.out.*;
import sa.uet.digitalwallet_system.domain.exception.CurrencyMismatchException;
import sa.uet.digitalwallet_system.domain.exception.InsufficientBalanceException;
import sa.uet.digitalwallet_system.domain.exception.WalletNotActiveException;
import sa.uet.digitalwallet_system.domain.exception.WalletNotFoundException;
import sa.uet.digitalwallet_system.domain.model.LinkedBankAccount;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock LoadWalletPort loadWalletPort;
    @Mock WalletBalancePort walletBalancePort;
    @Mock LoadLinkedBankPort loadLinkedBankPort;
    @Mock SaveTransactionPort saveTransactionPort;
    @Mock LoadTransactionPort loadTransactionPort;
    @InjectMocks TransactionService service;

    @Test
    void transferToLowerIdWalletCreditsTargetFirst() {
        stubTransfer(wallet(20L, "ACTIVE"), wallet(10L, "ACTIVE"));
        when(walletBalancePort.credit(10L, 100L)).thenReturn(true);
        when(walletBalancePort.debit(20L, 100L)).thenReturn(true);
        when(saveTransactionPort.save(any())).thenAnswer(c -> c.getArgument(0));

        service.transfer(new TransferCommand(20L, "WAL10", 100L, null));

        InOrder order = inOrder(walletBalancePort);
        order.verify(walletBalancePort).credit(10L, 100L);
        order.verify(walletBalancePort).debit(20L, 100L);
    }

    @Test
    void transferToHigherIdWalletDebitsSourceFirst() {
        stubTransfer(wallet(10L, "ACTIVE"), wallet(20L, "ACTIVE"));
        when(walletBalancePort.debit(10L, 100L)).thenReturn(true);
        when(walletBalancePort.credit(20L, 100L)).thenReturn(true);
        when(saveTransactionPort.save(any())).thenAnswer(c -> c.getArgument(0));

        service.transfer(new TransferCommand(10L, "WAL20", 100L, null));

        InOrder order = inOrder(walletBalancePort);
        order.verify(walletBalancePort).debit(10L, 100L);
        order.verify(walletBalancePort).credit(20L, 100L);
    }

    @Test
    void transferBetweenDifferentCurrenciesIsRejectedBeforeAnyBalanceChange() {
        stubTransfer(wallet(10L, "ACTIVE").withCurrency("VND"), wallet(20L, "ACTIVE").withCurrency("USD"));

        assertThrows(CurrencyMismatchException.class,
                () -> service.transfer(new TransferCommand(10L, "WAL20", 100L, null)));
        verifyNoInteractions(walletBalancePort, saveTransactionPort);
    }

    @Test
    void transferBetweenSameCurrencyWalletsSucceeds() {
        stubTransfer(wallet(10L, "ACTIVE").withCurrency("USD"), wallet(20L, "ACTIVE").withCurrency("USD"));
        when(walletBalancePort.debit(10L, 100L)).thenReturn(true);
        when(walletBalancePort.credit(20L, 100L)).thenReturn(true);
        when(saveTransactionPort.save(any())).thenAnswer(c -> c.getArgument(0));

        service.transfer(new TransferCommand(10L, "WAL20", 100L, null));

        verify(saveTransactionPort).save(any());
    }

    @Test
    void transferFailingDebitAfterCreditThrowsSoTransactionRollsBack() {
        stubTransfer(wallet(20L, "ACTIVE"), wallet(10L, "ACTIVE"));
        when(walletBalancePort.credit(10L, 100L)).thenReturn(true);
        when(walletBalancePort.debit(20L, 100L)).thenReturn(false);

        assertThrows(InsufficientBalanceException.class,
                () -> service.transfer(new TransferCommand(20L, "WAL10", 100L, null)));
        verifyNoInteractions(saveTransactionPort);
    }

    @Test
    void transferToLowerIdWalletWithInsufficientBalanceSkipsTargetLock() {
        stubTransfer(wallet(20L, "ACTIVE").withBalance(50L), wallet(10L, "ACTIVE"));

        assertThrows(InsufficientBalanceException.class,
                () -> service.transfer(new TransferCommand(20L, "WAL10", 100L, null)));
        verifyNoInteractions(walletBalancePort, saveTransactionPort);
    }

    @Test
    void failedDebitOnWalletFrozenMeanwhileReportsNotActive() {
        Wallet active = wallet(10L, "ACTIVE");
        when(loadWalletPort.loadById(10L))
                .thenReturn(Optional.of(active))
                .thenReturn(Optional.of(wallet(10L, "FROZEN")));
        stubActiveBank();
        when(walletBalancePort.debit(10L, 100L)).thenReturn(false);

        assertThrows(WalletNotActiveException.class,
                () -> service.withdraw(new WithdrawCommand(10L, 501L, 100L, null)));
        verifyNoInteractions(saveTransactionPort);
    }

    @Test
    void failedDebitOnDeletedWalletReportsNotFound() {
        when(loadWalletPort.loadById(10L))
                .thenReturn(Optional.of(wallet(10L, "ACTIVE")))
                .thenReturn(Optional.empty());
        stubActiveBank();
        when(walletBalancePort.debit(10L, 100L)).thenReturn(false);

        assertThrows(WalletNotFoundException.class,
                () -> service.withdraw(new WithdrawCommand(10L, 501L, 100L, null)));
    }

    @Test
    void failedCreditOnActiveWalletReportsBalanceLimitExceeded() {
        when(loadWalletPort.loadById(10L)).thenReturn(Optional.of(wallet(10L, "ACTIVE")));
        stubActiveBank();
        when(walletBalancePort.credit(10L, 100L)).thenReturn(false);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.topup(new TopupCommand(10L, 501L, 100L, null)));
        assertTrue(ex.getMessage().toLowerCase().contains("limit"));
        verifyNoInteractions(saveTransactionPort);
    }

    @Test
    void withdrawNeverWritesBalanceDirectly() {
        when(loadWalletPort.loadById(10L)).thenReturn(Optional.of(wallet(10L, "ACTIVE")));
        stubActiveBank();
        when(walletBalancePort.debit(10L, 100L)).thenReturn(true);
        when(saveTransactionPort.save(any(Transaction.class))).thenAnswer(c -> c.getArgument(0));

        service.withdraw(new WithdrawCommand(10L, 501L, 100L, null));

        verify(walletBalancePort).debit(10L, 100L);
        verify(walletBalancePort, never()).credit(anyLong(), anyLong());
    }

    private void stubTransfer(Wallet source, Wallet target) {
        when(loadWalletPort.loadById(source.getId())).thenReturn(Optional.of(source));
        when(loadWalletPort.loadByWalletNumber(target.getWalletNumber())).thenReturn(Optional.of(target));
    }

    private void stubActiveBank() {
        when(loadLinkedBankPort.loadByIdAndWalletId(501L, 10L)).thenReturn(Optional.of(
                LinkedBankAccount.builder().id(501L).walletId(10L).status("ACTIVE").build()));
    }

    private Wallet wallet(Long id, String status) {
        return Wallet.builder().id(id).userId(id).walletNumber("WAL" + id)
                .balance(1000L).status(status).build();
    }
}
