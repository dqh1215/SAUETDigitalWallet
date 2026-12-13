package sa.uet.digitalwallet_system.domain.exception;

/** A request with the same Idempotency-Key is still being processed; retry with the same key. */
public class IdempotencyRequestInProgressException extends RuntimeException {
    public IdempotencyRequestInProgressException() {
        super("A request with this Idempotency-Key is still being processed");
    }
}
