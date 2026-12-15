package sa.uet.digitalwallet_system.adapter.out.security;

import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import sa.uet.digitalwallet_system.application.port.out.TokenGeneratorPort;
import sa.uet.digitalwallet_system.config.JwtKeys;
import sa.uet.digitalwallet_system.domain.model.User;

import javax.crypto.SecretKey;
import java.util.Date;

@Component
public class JwtTokenGenerator implements TokenGeneratorPort {

    private final SecretKey key;
    private final long jwtExpirationMs;

    public JwtTokenGenerator(@Value("${app.jwt.secret}") String jwtSecret,
                             @Value("${app.jwt.expiration-ms}") long jwtExpirationMs) {
        this.key = JwtKeys.hmacKey(jwtSecret);
        if (jwtExpirationMs <= 0) {
            throw new IllegalStateException("app.jwt.expiration-ms (env APP_JWT_EXPIRATION_MS) must be positive");
        }
        this.jwtExpirationMs = jwtExpirationMs;
    }

    @Override
    public String generateToken(User user) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + jwtExpirationMs);

        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("username", user.getUsername())
                .claim("role", user.getRole())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key)
                .compact();
    }
}
