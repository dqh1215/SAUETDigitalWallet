package sa.uet.digitalwallet_system.adapter.out.persistence.event;

/**
 * A wallet row was written (balance, or a new wallet). Published by the persistence adapters so
 * read models (the Redis cache) can drop stale copies once the transaction commits.
 *
 * @param userId owner, when the writer knows it; {@code null} for balance updates by wallet id
 */
public record WalletChangedEvent(Long walletId, Long userId) {
}
