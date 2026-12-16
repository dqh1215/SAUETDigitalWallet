package sa.uet.digitalwallet_system.adapter.out.redis;

import lombok.RequiredArgsConstructor;
import org.springframework.transaction.event.TransactionalEventListener;
import sa.uet.digitalwallet_system.adapter.out.persistence.event.LinkedBanksChangedEvent;
import sa.uet.digitalwallet_system.adapter.out.persistence.event.WalletChangedEvent;

/**
 * Drops cached copies <b>after the transaction commits</b> (a rolled-back debit must not touch the
 * cache, and invalidating before commit would let a reader re-cache the old row). Runs in the
 * request thread, so the response the client gets is already consistent with the cache.
 * {@code fallbackExecution} covers writes made outside a transaction.
 */
@RequiredArgsConstructor
public class ReadCacheInvalidator {

    private final RedisReadCache cache;

    @TransactionalEventListener(fallbackExecution = true)
    public void onWalletChanged(WalletChangedEvent event) {
        Long userId = event.userId();
        if (userId == null) {
            String owner = cache.get(CachingWalletQueryAdapter.ownerKey(event.walletId()));
            if (owner == null) {
                return; // no owner mapping => no cached list can contain this wallet
            }
            userId = Long.valueOf(owner);
        }
        cache.invalidate(CachingWalletQueryAdapter.NAME, userId);
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onLinkedBanksChanged(LinkedBanksChangedEvent event) {
        cache.invalidate(CachingLinkedBankQueryAdapter.NAME, event.walletId());
    }
}
