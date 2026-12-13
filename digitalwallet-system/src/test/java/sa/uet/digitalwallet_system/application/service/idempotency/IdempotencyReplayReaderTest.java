package sa.uet.digitalwallet_system.application.service.idempotency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.application.port.out.LoadTransactionPort;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyKeyReuseException;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyRequestInProgressException;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;
import sa.uet.digitalwallet_system.domain.model.Transaction;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdempotencyReplayReaderTest {

    @Mock IdempotencyPort idempotencyPort;
    @Mock LoadTransactionPort loadTransactionPort;
    @InjectMocks IdempotencyReplayReader reader;

    @Test
    void completedKeyWithSameHashReplaysTransaction() {
        record("h1", 7L);
        Transaction tx = Transaction.builder().id(7L).referenceCode("ref-7").build();
        when(loadTransactionPort.loadById(7L)).thenReturn(Optional.of(tx));
        assertSame(tx, reader.replay(99L, "k", "h1"));
    }

    @Test
    void differentHashIsRejectedWith422() {
        record("h1", 7L);
        assertThrows(IdempotencyKeyReuseException.class, () -> reader.replay(99L, "k", "h2"));
        verifyNoInteractions(loadTransactionPort);
    }

    @Test
    void differentHashWinsOverInProgress() {
        record("h1", null);
        assertThrows(IdempotencyKeyReuseException.class, () -> reader.replay(99L, "k", "h2"));
    }

    @Test
    void notYetCompletedKeyIsInProgress() {
        record("h1", null);
        assertThrows(IdempotencyRequestInProgressException.class, () -> reader.replay(99L, "k", "h1"));
    }

    @Test
    void vanishedKeyAsksClientToRetry() {
        when(idempotencyPort.findByUserIdAndKey(99L, "k")).thenReturn(Optional.empty());
        assertThrows(IdempotencyRequestInProgressException.class, () -> reader.replay(99L, "k", "h1"));
    }

    private void record(String hash, Long txId) {
        when(idempotencyPort.findByUserIdAndKey(99L, "k")).thenReturn(Optional.of(
                IdempotencyRecord.builder().id(1L).userId(99L).idemKey("k")
                        .requestHash(hash).transactionId(txId).build()));
    }
}
