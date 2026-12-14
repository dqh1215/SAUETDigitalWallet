package sa.uet.digitalwallet_system.domain.model;

import java.time.LocalDateTime;

/**
 * Keyset position in a wallet's history, ordered by (createdAt DESC, id DESC).
 * A page "after" this cursor contains strictly older entries.
 */
public record TransactionCursor(LocalDateTime createdAt, Long id) {

    /** Position before the newest possible entry: the first page. */
    public static final TransactionCursor START =
            new TransactionCursor(LocalDateTime.of(9999, 12, 31, 23, 59, 59), Long.MAX_VALUE);

    public static TransactionCursor of(Transaction tx) {
        return new TransactionCursor(tx.getCreatedAt(), tx.getId());
    }
}
