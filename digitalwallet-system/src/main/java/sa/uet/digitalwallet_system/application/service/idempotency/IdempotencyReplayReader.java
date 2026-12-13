package sa.uet.digitalwallet_system.application.service.idempotency;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.application.port.out.LoadTransactionPort;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyKeyReuseException;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyRequestInProgressException;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;
import sa.uet.digitalwallet_system.domain.model.Transaction;

/** Resolves a duplicate key in a fresh transaction, after the failed attempt has rolled back. */
@Component
@RequiredArgsConstructor
public class IdempotencyReplayReader {

    private final IdempotencyPort idempotencyPort;
    private final LoadTransactionPort loadTransactionPort;

    @Transactional(readOnly = true)
    public Transaction replay(Long userId, String idemKey, String requestHash) {
        IdempotencyRecord record = idempotencyPort.findByUserIdAndKey(userId, idemKey)
                // Row vanished (cleaned up between our insert and this read): let the client retry.
                .orElseThrow(IdempotencyRequestInProgressException::new);
        if (!record.getRequestHash().equals(requestHash)) {
            throw new IdempotencyKeyReuseException();
        }
        if (!record.isCompleted()) {
            throw new IdempotencyRequestInProgressException();
        }
        return loadTransactionPort.loadById(record.getTransactionId())
                .orElseThrow(() -> new IllegalStateException(
                        "Transaction " + record.getTransactionId() + " referenced by idempotency key is missing"));
    }
}
