package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletCommand;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.UnsupportedCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.WalletNotFoundException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {
    private static final long USER_ID = 1L;
    private static final Wallet DEFAULT_WALLET = Wallet.builder()
            .id(10L).userId(USER_ID).currency("VND").isDefault(true).balance(500000L).build();
    private static final Wallet USD_WALLET = Wallet.builder()
            .id(9L).userId(USER_ID).currency("USD").isDefault(false).balance(725L).build();

    @Mock private LoadWalletPort loadWalletPort;
    @Mock private SaveWalletPort saveWalletPort;
    @Mock private WalletNumberGenerator walletNumberGenerator;
    @Mock private WalletCreationRetry walletCreationRetry;
    @InjectMocks private WalletService walletService;

    @Test
    void legacyLookupReturnsDefaultWallet() {
        when(loadWalletPort.loadDefaultByUserId(USER_ID)).thenReturn(Optional.of(DEFAULT_WALLET));

        assertEquals(DEFAULT_WALLET, walletService.getWallet(USER_ID));
    }

    @Test
    void absentDefaultWalletIsRejected() {
        assertThrows(WalletNotFoundException.class, () -> walletService.getWallet(USER_ID));
    }

    @Test
    void looksUpWalletByIdAndOwner() {
        when(loadWalletPort.loadByIdAndUserId(9L, USER_ID)).thenReturn(Optional.of(USD_WALLET));

        assertEquals(USD_WALLET, walletService.getWallet(USER_ID, 9L));
        assertThrows(WalletNotFoundException.class, () -> walletService.getWallet(2L, 9L));
        verify(loadWalletPort).loadByIdAndUserId(9L, 2L);
        verifyNoMoreInteractions(loadWalletPort);
    }

    @Test
    void listsWalletsWithDefaultFirst() {
        when(loadWalletPort.loadAllByUserId(USER_ID)).thenReturn(List.of(USD_WALLET, DEFAULT_WALLET));

        assertEquals(List.of(DEFAULT_WALLET, USD_WALLET), walletService.listWallets(USER_ID));
    }

    @Test
    void refusesToCreateUsdWithoutTheDefaultWallet() {
        runCreation("USD");

        assertThrows(WalletNotFoundException.class,
                () -> walletService.createWallet(new CreateWalletCommand(USER_ID, "USD")));
        verify(loadWalletPort).loadDefaultByUserId(USER_ID);
        verifyNoMoreInteractions(loadWalletPort);
        verifyNoInteractions(saveWalletPort, walletNumberGenerator);
    }

    @Test
    void createsActiveUsdWalletWithZeroCentBalance() {
        runCreation("USD");
        when(loadWalletPort.loadDefaultByUserId(USER_ID)).thenReturn(Optional.of(DEFAULT_WALLET));
        when(walletNumberGenerator.generate()).thenReturn("123456789012");
        when(saveWalletPort.save(any())).thenAnswer(invocation ->
                invocation.<Wallet>getArgument(0).withId(11L));

        Wallet wallet = walletService.createWallet(new CreateWalletCommand(USER_ID, "USD"));

        assertAll(
                () -> assertEquals(11L, wallet.getId()),
                () -> assertEquals(USER_ID, wallet.getUserId()),
                () -> assertEquals("123456789012", wallet.getWalletNumber()),
                () -> assertEquals(0L, wallet.getBalance()),
                () -> assertEquals("USD", wallet.getCurrency()),
                () -> assertFalse(wallet.getIsDefault()),
                () -> assertEquals("ACTIVE", wallet.getStatus()),
                () -> assertEquals(0L, wallet.getVersion()),
                () -> assertNotNull(wallet.getCreatedAt()),
                () -> assertEquals(wallet.getCreatedAt(), wallet.getUpdatedAt()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"VND", "USD"})
    void rejectsDuplicateCurrency(String currency) {
        runCreation(currency);
        when(loadWalletPort.loadDefaultByUserId(USER_ID)).thenReturn(Optional.of(DEFAULT_WALLET));
        when(loadWalletPort.existsByUserIdAndCurrency(USER_ID, currency)).thenReturn(true);

        assertThrows(DuplicateWalletCurrencyException.class,
                () -> walletService.createWallet(new CreateWalletCommand(USER_ID, currency)));
        verifyNoInteractions(saveWalletPort, walletNumberGenerator);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"EUR", "usd"})
    void rejectsUnsupportedCurrency(String currency) {
        assertThrows(UnsupportedCurrencyException.class,
                () -> walletService.createWallet(new CreateWalletCommand(USER_ID, currency)));
        verifyNoInteractions(loadWalletPort, saveWalletPort, walletNumberGenerator, walletCreationRetry);
    }

    private void runCreation(String currency) {
        when(walletCreationRetry.execute(eq(currency), any())).thenAnswer(invocation ->
                invocation.<Supplier<Wallet>>getArgument(1).get());
    }
}
