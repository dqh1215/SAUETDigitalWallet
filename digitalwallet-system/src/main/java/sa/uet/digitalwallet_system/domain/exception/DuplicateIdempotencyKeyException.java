package sa.uet.digitalwallet_system.domain.exception;

public class DuplicateIdempotencyKeyException extends RuntimeException {
    public DuplicateIdempotencyKeyException(Long userId, String idemKey) {
        super("Idempotency key already exists for user " + userId + ": " + idemKey);
    }
}
