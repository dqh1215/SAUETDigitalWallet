package sa.uet.digitalwallet_system.adapter.out.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import sa.uet.digitalwallet_system.config.JwtKeys;
import sa.uet.digitalwallet_system.domain.model.User;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenGeneratorTest {

    private static final String SECRET = "a".repeat(32);

    @Test
    void nonPositiveExpirationFailsFast() {
        assertThrows(IllegalStateException.class, () -> new JwtTokenGenerator(SECRET, 0L));
        assertThrows(IllegalStateException.class, () -> new JwtTokenGenerator(SECRET, -1000L));
    }

    @Test
    void generatesSignedTokenWithConfiguredLifetime() {
        JwtTokenGenerator generator = new JwtTokenGenerator(SECRET, 60_000L);
        User user = User.builder().id(42L).username("alice").role("ROLE_USER").build();

        String token = generator.generateToken(user);

        Claims claims = Jwts.parser()
                .verifyWith(JwtKeys.hmacKey(SECRET))
                .build()
                .parseSignedClaims(token)
                .getPayload();
        assertEquals("42", claims.getSubject());
        assertEquals("ROLE_USER", claims.get("role", String.class));
        assertEquals(60_000L, claims.getExpiration().getTime() - claims.getIssuedAt().getTime());
    }
}
