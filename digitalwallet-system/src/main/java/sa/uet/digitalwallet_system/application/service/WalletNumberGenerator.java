package sa.uet.digitalwallet_system.application.service;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;

@Component
public class WalletNumberGenerator {

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        return Long.toString(
                random.nextLong(
                        100_000_000_000L,
                        1_000_000_000_000L
                )
        );
    }
}