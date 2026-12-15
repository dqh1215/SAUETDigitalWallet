package sa.uet.digitalwallet_system.adapter.out.persistence;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.WalletBalanceRepository;
import sa.uet.digitalwallet_system.application.port.out.WalletBalancePort;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Component
@RequiredArgsConstructor
public class WalletBalanceAdapter implements WalletBalancePort {

    private final WalletBalanceRepository repository;

    @Override
    public boolean debit(Long walletId, long amount) {
        requirePositive(amount);
        return repository.debit(walletId, amount, LocalDateTime.now(ZoneOffset.UTC)) == 1;
    }

    @Override
    public boolean credit(Long walletId, long amount) {
        requirePositive(amount);
        long maxAllowed = Long.MAX_VALUE - amount;
        return repository.credit(walletId, amount, LocalDateTime.now(ZoneOffset.UTC), maxAllowed) == 1;
    }

    private void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
    }
}
