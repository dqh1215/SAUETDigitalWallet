package sa.uet.digitalwallet_system.application.port.in;

import sa.uet.digitalwallet_system.domain.model.Transaction;

/** Result of an idempotent call; {@code replayed} is true when an earlier result was returned. */
public record IdempotentResult(Transaction transaction, boolean replayed) {

    public static IdempotentResult fresh(Transaction tx) {
        return new IdempotentResult(tx, false);
    }

    public static IdempotentResult replayed(Transaction tx) {
        return new IdempotentResult(tx, true);
    }
}
