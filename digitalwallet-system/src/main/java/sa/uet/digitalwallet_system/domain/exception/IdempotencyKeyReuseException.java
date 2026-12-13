package sa.uet.digitalwallet_system.domain.exception;

/** Same Idempotency-Key was sent again with a different request body. */
public class IdempotencyKeyReuseException extends RuntimeException {
    public IdempotencyKeyReuseException() {
        super("Idempotency-Key was already used with a different request");
    }
}
