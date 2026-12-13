package sa.uet.digitalwallet_system.application.port.in;

/**
 * Money-moving use cases guarded by a client Idempotency-Key, scoped per user.
 * The same key + same request executes once; later calls replay the stored result.
 */
public interface IdempotentTransactionUseCase {

    IdempotentResult topup(Long userId, String idempotencyKey, TopupCommand command);

    IdempotentResult withdraw(Long userId, String idempotencyKey, WithdrawCommand command);

    IdempotentResult transfer(Long userId, String idempotencyKey, TransferCommand command);
}
