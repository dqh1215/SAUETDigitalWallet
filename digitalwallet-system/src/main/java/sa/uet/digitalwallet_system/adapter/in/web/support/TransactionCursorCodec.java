package sa.uet.digitalwallet_system.adapter.in.web.support;

import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;

/** Opaque, URL-safe cursor: base64url("createdAt|id"). Clients must treat it as a token. */
public final class TransactionCursorCodec {

    private TransactionCursorCodec() {}

    public static String encode(TransactionCursor cursor) {
        if (cursor == null) {
            return null;
        }
        String raw = cursor.createdAt() + "|" + cursor.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** @return null for a blank token (first page) */
    public static TransactionCursor decode(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token.trim()), StandardCharsets.UTF_8);
            int sep = raw.lastIndexOf('|');
            if (sep <= 0) {
                throw new IllegalArgumentException();
            }
            LocalDateTime createdAt = LocalDateTime.parse(raw.substring(0, sep));
            long id = Long.parseLong(raw.substring(sep + 1));
            if (id <= 0) {
                throw new IllegalArgumentException();
            }
            return new TransactionCursor(createdAt, id);
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid cursor");
        }
    }
}
