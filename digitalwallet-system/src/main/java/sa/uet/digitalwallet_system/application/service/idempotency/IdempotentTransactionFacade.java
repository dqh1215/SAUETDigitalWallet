package sa.uet.digitalwallet_system.application.service.idempotency;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.domain.exception.DuplicateIdempotencyKeyException;
import sa.uet.digitalwallet_system.domain.model.Transaction;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/**
 * Entry point for idempotent money movements. Deliberately NOT transactional:
 * facade -> RetryingExecutor -> IdempotentTxExecutor (@Transactional) -> TransactionService (joins).
 * Every retry therefore runs in a brand-new transaction, and replay reads happen after rollback.
 */
@Service
public class IdempotentTransactionFacade implements IdempotentTransactionUseCase {

    private final RetryingExecutor retryingExecutor;
    private final IdempotentTxExecutor txExecutor;
    private final IdempotencyReplayReader replayReader;
    private final TopupUseCase topupUseCase;
    private final WithdrawUseCase withdrawUseCase;
    private final TransferUseCase transferUseCase;
    private final Duration ttl;

    public IdempotentTransactionFacade(RetryingExecutor retryingExecutor,
                                       IdempotentTxExecutor txExecutor,
                                       IdempotencyReplayReader replayReader,
                                       TopupUseCase topupUseCase,
                                       WithdrawUseCase withdrawUseCase,
                                       TransferUseCase transferUseCase,
                                       @Value("${app.idempotency.ttl-hours:24}") long ttlHours) {
        this.retryingExecutor = retryingExecutor;
        this.txExecutor = txExecutor;
        this.replayReader = replayReader;
        this.topupUseCase = topupUseCase;
        this.withdrawUseCase = withdrawUseCase;
        this.transferUseCase = transferUseCase;
        this.ttl = Duration.ofHours(ttlHours);
    }

    @Override
    public IdempotentResult topup(Long userId, String key, TopupCommand c) {
        String hash = RequestHasher.hash("TOPUP", c.getWalletId(), c.getLinkedBankAccountId(),
                c.getAmount(), c.getDescription());
        return execute(userId, key, hash, () -> topupUseCase.topup(c));
    }

    @Override
    public IdempotentResult withdraw(Long userId, String key, WithdrawCommand c) {
        String hash = RequestHasher.hash("WITHDRAW", c.getWalletId(), c.getLinkedBankAccountId(),
                c.getAmount(), c.getDescription());
        return execute(userId, key, hash, () -> withdrawUseCase.withdraw(c));
    }

    @Override
    public IdempotentResult transfer(Long userId, String key, TransferCommand c) {
        String hash = RequestHasher.hash("TRANSFER", c.getSourceWalletId(), c.getTargetWalletNumber(),
                c.getAmount(), c.getDescription());
        return execute(userId, key, hash, () -> transferUseCase.transfer(c));
    }

    private IdempotentResult execute(Long userId, String key, String hash, Supplier<Transaction> action) {
        try {
            Transaction tx = retryingExecutor.run(() ->
                    txExecutor.execute(userId, key, hash, LocalDateTime.now(ZoneOffset.UTC).plus(ttl), action));
            return IdempotentResult.fresh(tx);
        } catch (DuplicateIdempotencyKeyException duplicate) {
            return IdempotentResult.replayed(replayReader.replay(userId, key, hash));
        }
    }
}
