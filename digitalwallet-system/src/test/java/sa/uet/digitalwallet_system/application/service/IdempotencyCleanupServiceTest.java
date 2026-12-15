package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class IdempotencyCleanupServiceTest {

    private final IdempotencyPort idempotencyPort = mock(IdempotencyPort.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);

    @BeforeEach
    void startTransactionPerBatch() {
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
    }

    @Test
    void deletesExpiredKeysAcrossMultipleShortTransactions() {
        IdempotencyCleanupService service = new IdempotencyCleanupService(idempotencyPort, manager, 2);
        when(idempotencyPort.deleteExpiredBatch(any(LocalDateTime.class), eq(2)))
                .thenReturn(2, 2, 1);

        service.cleanup();

        verify(idempotencyPort, times(3)).deleteExpiredBatch(any(LocalDateTime.class), eq(2));
        verify(manager, times(3)).getTransaction(any());
        verify(manager, times(3)).commit(any());
    }

    @Test
    void stopsImmediatelyWhenNoExpiredKeysExist() {
        IdempotencyCleanupService service = new IdempotencyCleanupService(idempotencyPort, manager, 100);
        when(idempotencyPort.deleteExpiredBatch(any(LocalDateTime.class), eq(100))).thenReturn(0);

        service.cleanup();

        verify(idempotencyPort, times(1)).deleteExpiredBatch(any(LocalDateTime.class), eq(100));
        verify(manager, times(1)).getTransaction(any());
        verify(manager, times(1)).commit(any());
    }

    @Test
    void rejectsNonPositiveBatchSize() {
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyCleanupService(idempotencyPort, manager, 0));
    }
}
