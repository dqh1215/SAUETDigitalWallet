package sa.uet.digitalwallet_system.application.service.idempotency;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.domain.exception.DuplicateIdempotencyKeyException;
import sa.uet.digitalwallet_system.domain.model.Transaction;

import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdempotentTransactionFacadeTest {

    @Mock IdempotentTxExecutor txExecutor;
    @Mock IdempotencyReplayReader replayReader;
    @Mock TopupUseCase topupUseCase;
    @Mock WithdrawUseCase withdrawUseCase;
    @Mock TransferUseCase transferUseCase;
    IdempotentTransactionFacade facade;

    private final TopupCommand cmd = new TopupCommand(10L, 501L, 250L, "x");
    private final Transaction tx = Transaction.builder().id(7L).referenceCode("ref-7").build();

    @BeforeEach
    void setUp() {
        facade = new IdempotentTransactionFacade(new RetryingExecutor(3, 1), txExecutor, replayReader,
                topupUseCase, withdrawUseCase, transferUseCase, 24);
    }

    @Test
    @SuppressWarnings("unchecked")
    void firstCallExecutesActionInsideTxExecutor() {
        when(txExecutor.execute(eq(99L), eq("k1"), anyString(), any(), any())).thenAnswer(c ->
                ((Supplier<Transaction>) c.getArgument(4)).get());
        when(topupUseCase.topup(cmd)).thenReturn(tx);

        IdempotentResult result = facade.topup(99L, "k1", cmd);

        assertFalse(result.replayed());
        assertSame(tx, result.transaction());
        verifyNoInteractions(replayReader);
    }

    @Test
    void duplicateKeyReplaysStoredResult() {
        when(txExecutor.execute(eq(99L), eq("k1"), anyString(), any(), any()))
                .thenThrow(new DuplicateIdempotencyKeyException(99L, "k1"));
        when(replayReader.replay(eq(99L), eq("k1"), anyString())).thenReturn(tx);

        IdempotentResult result = facade.topup(99L, "k1", cmd);

        assertTrue(result.replayed());
        assertEquals("ref-7", result.transaction().getReferenceCode());
        verifyNoInteractions(topupUseCase);
    }

    @Test
    void lockContentionRetriesInNewTransaction() {
        when(txExecutor.execute(eq(99L), eq("k1"), anyString(), any(), any()))
                .thenThrow(new CannotAcquireLockException("lock wait timeout"))
                .thenReturn(tx);

        assertSame(tx, facade.topup(99L, "k1", cmd).transaction());
        verify(txExecutor, times(2)).execute(eq(99L), eq("k1"), anyString(), any(), any());
    }

    @Test
    void hashDependsOnRequestContent() {
        ArgumentCaptor<String> hashes = ArgumentCaptor.forClass(String.class);
        when(txExecutor.execute(anyLong(), anyString(), hashes.capture(), any(), any())).thenReturn(tx);

        facade.topup(99L, "k1", cmd);
        facade.topup(99L, "k2", new TopupCommand(10L, 501L, 250L, "x"));
        facade.topup(99L, "k3", new TopupCommand(10L, 501L, 251L, "x"));
        facade.withdraw(99L, "k4", new WithdrawCommand(10L, 501L, 250L, "x"));

        var h = hashes.getAllValues();
        assertEquals(h.get(0), h.get(1));
        assertNotEquals(h.get(0), h.get(2));
        assertNotEquals(h.get(0), h.get(3), "TOPUP and WITHDRAW with same fields must differ");
    }
}
