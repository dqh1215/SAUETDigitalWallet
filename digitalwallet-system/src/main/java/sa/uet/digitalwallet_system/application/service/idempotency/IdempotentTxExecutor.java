package sa.uet.digitalwallet_system.application.service.idempotency;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;
import sa.uet.digitalwallet_system.domain.model.Transaction;

import java.time.LocalDateTime;
import java.util.function.Supplier;

/**
 * One DB transaction for key + balance + ledger: either all commit or nothing does.
 * A concurrent request with the same key blocks on the unique index until this one commits,
 * then fails with DuplicateIdempotencyKeyException and replays the stored result.
 * Business errors roll back the key too, so the client may reuse it.
 */
@Component
@RequiredArgsConstructor
public class IdempotentTxExecutor {

    private final IdempotencyPort idempotencyPort;

    @Transactional
    public Transaction execute(Long userId, String idemKey, String requestHash,
                               LocalDateTime expiresAt, Supplier<Transaction> action) {
        IdempotencyRecord record = idempotencyPort.insert(userId, idemKey, requestHash, expiresAt);
        Transaction tx = action.get();
        if (!idempotencyPort.attachTransaction(record.getId(), tx.getId())) {
            throw new IllegalStateException("Idempotency key " + record.getId() + " was already attached");
        }
        return tx;
    }
}
