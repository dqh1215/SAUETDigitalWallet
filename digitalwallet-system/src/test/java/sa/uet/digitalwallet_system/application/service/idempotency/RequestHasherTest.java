package sa.uet.digitalwallet_system.application.service.idempotency;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestHasherTest {

    @Test
    void sameFieldsGiveSameHash() {
        assertEquals(RequestHasher.hash("TOPUP", 10L, 501L, 250L, "x"),
                RequestHasher.hash("TOPUP", 10L, 501L, 250L, "x"));
    }

    @Test
    void hashIs64HexChars() {
        assertTrue(RequestHasher.hash("a").matches("[0-9a-f]{64}"));
    }

    @Test
    void fieldBoundariesAreNotAmbiguous() {
        assertNotEquals(RequestHasher.hash("ab", "c"), RequestHasher.hash("a", "bc"));
    }

    @Test
    void nullDiffersFromEmptyString() {
        assertNotEquals(RequestHasher.hash("TOPUP", null), RequestHasher.hash("TOPUP", ""));
    }

    @Test
    void differentAmountChangesHash() {
        assertNotEquals(RequestHasher.hash("TOPUP", 10L, 250L), RequestHasher.hash("TOPUP", 10L, 251L));
    }
}
