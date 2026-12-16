package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.springframework.context.ApplicationEventPublisher;
import sa.uet.digitalwallet_system.adapter.out.persistence.event.WalletChangedEvent;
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
    private final ApplicationEventPublisher events;

    @Override
    public boolean debit(Long walletId, long amount) {
        requirePositive(amount);
        return changed(walletId, repository.debit(walletId, amount, LocalDateTime.now(ZoneOffset.UTC)) == 1);
    }

    @Override
    public boolean credit(Long walletId, long amount) {
        requirePositive(amount);
        long maxAllowed = Long.MAX_VALUE - amount;
        return changed(walletId, repository.credit(walletId, amount, LocalDateTime.now(ZoneOffset.UTC), maxAllowed) == 1);
    }

    private boolean changed(Long walletId, boolean updated) {
        if (updated) {
            events.publishEvent(new WalletChangedEvent(walletId, null));
        }
        return updated;
    }

    private void requirePositive(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
    }
}
