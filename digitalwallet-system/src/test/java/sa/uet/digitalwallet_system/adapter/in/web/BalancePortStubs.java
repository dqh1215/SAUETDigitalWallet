package sa.uet.digitalwallet_system.adapter.in.web;

import sa.uet.digitalwallet_system.application.port.out.WalletBalancePort;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

/** Makes a mocked WalletBalancePort behave like the conditional UPDATEs for the given wallets. */
final class BalancePortStubs {
    private BalancePortStubs() {}

    static void simulate(WalletBalancePort port, Wallet... wallets) {
        for (Wallet w : wallets) {
            boolean active = "ACTIVE".equals(w.getStatus());
            lenient().when(port.debit(eq(w.getId()), anyLong()))
                    .thenAnswer(call -> active && w.getBalance() >= call.<Long>getArgument(1));
            lenient().when(port.credit(eq(w.getId()), anyLong())).thenReturn(active);
        }
    }
}
