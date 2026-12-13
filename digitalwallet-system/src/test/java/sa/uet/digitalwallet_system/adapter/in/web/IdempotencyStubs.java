package sa.uet.digitalwallet_system.adapter.in.web;

import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.lenient;

/** Makes a mocked IdempotencyPort accept every key as new (first-time request). */
final class IdempotencyStubs {
    private IdempotencyStubs() {}

    static void acceptAll(IdempotencyPort port) {
        lenient().when(port.insert(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(c -> IdempotencyRecord.builder().id(1L)
                        .userId(c.getArgument(0)).idemKey(c.getArgument(1)).requestHash(c.getArgument(2))
                        .build());
        lenient().when(port.attachTransaction(anyLong(), any())).thenReturn(true);
    }
}
