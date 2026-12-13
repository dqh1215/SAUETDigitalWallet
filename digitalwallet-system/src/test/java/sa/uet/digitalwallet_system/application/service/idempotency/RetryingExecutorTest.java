package sa.uet.digitalwallet_system.application.service.idempotency;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import sa.uet.digitalwallet_system.domain.exception.InsufficientBalanceException;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RetryingExecutorTest {

    private final RetryingExecutor executor = new RetryingExecutor(3, 1);

    @Test
    void succeedsAfterTransientLockFailure() {
        AtomicInteger calls = new AtomicInteger();
        String result = executor.run(() -> {
            if (calls.incrementAndGet() < 3) throw new CannotAcquireLockException("deadlock");
            return "ok";
        });
        assertEquals("ok", result);
        assertEquals(3, calls.get());
    }

    @Test
    void givesUpAfterMaxAttempts() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(PessimisticLockingFailureException.class, () -> executor.run(() -> {
            calls.incrementAndGet();
            throw new CannotAcquireLockException("deadlock");
        }));
        assertEquals(3, calls.get());
    }

    @Test
    void doesNotRetryBusinessErrors() {
        AtomicInteger calls = new AtomicInteger();
        assertThrows(InsufficientBalanceException.class, () -> executor.run(() -> {
            calls.incrementAndGet();
            throw new InsufficientBalanceException();
        }));
        assertEquals(1, calls.get());
    }

    @Test
    void backoffStaysWithinBounds() {
        RetryingExecutor e = new RetryingExecutor(3, 20);
        for (int i = 0; i < 100; i++) {
            long b = e.backoff(2);
            assertTrue(b >= 20 && b < 80, "backoff " + b);
        }
    }
}
