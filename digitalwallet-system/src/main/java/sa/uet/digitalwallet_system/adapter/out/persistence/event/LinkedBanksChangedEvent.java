package sa.uet.digitalwallet_system.adapter.out.persistence.event;

/** A linked bank account of {@code walletId} was added or unlinked. */
public record LinkedBanksChangedEvent(Long walletId) {
}
