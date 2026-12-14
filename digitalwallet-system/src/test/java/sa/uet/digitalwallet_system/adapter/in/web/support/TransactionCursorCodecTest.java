package sa.uet.digitalwallet_system.adapter.in.web.support;

import org.junit.jupiter.api.Test;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class TransactionCursorCodecTest {

    @Test
    void roundTripKeepsMillisAndId() {
        TransactionCursor c = new TransactionCursor(LocalDateTime.of(2026, 12, 14, 9, 30, 15, 123_000_000), 42L);
        String token = TransactionCursorCodec.encode(c);
        assertTrue(token.matches("[A-Za-z0-9_-]+"), "URL-safe without padding: " + token);
        assertEquals(c, TransactionCursorCodec.decode(token));
    }

    @Test
    void blankTokenMeansFirstPage() {
        assertNull(TransactionCursorCodec.decode(null));
        assertNull(TransactionCursorCodec.decode(" "));
        assertNull(TransactionCursorCodec.encode(null));
    }

    @Test
    void malformedTokensAreRejected() {
        for (String bad : new String[]{"!!!", "abc", enc("no-separator"), enc("2026-12-14T09:30|x"),
                enc("not-a-date|5"), enc("2026-12-14T09:30|0")}) {
            assertThrows(IllegalArgumentException.class, () -> TransactionCursorCodec.decode(bad), bad);
        }
    }

    private static String enc(String raw) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes());
    }
}
