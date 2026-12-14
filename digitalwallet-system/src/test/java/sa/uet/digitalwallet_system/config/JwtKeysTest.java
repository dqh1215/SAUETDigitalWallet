package sa.uet.digitalwallet_system.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JwtKeysTest {

    @Test
    void missingSecretFailsFast() {
        assertThrows(IllegalStateException.class, () -> JwtKeys.hmacKey(null));
        assertThrows(IllegalStateException.class, () -> JwtKeys.hmacKey("  "));
    }

    @Test
    void secretShorterThan256BitsIsRejected() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> JwtKeys.hmacKey("a".repeat(31)));
        assertTrue(ex.getMessage().contains("32 bytes"));
    }

    @Test
    void validSecretBuildsHs256Key() {
        assertEquals("HmacSHA256", JwtKeys.hmacKey("a".repeat(32)).getAlgorithm());
    }
}
