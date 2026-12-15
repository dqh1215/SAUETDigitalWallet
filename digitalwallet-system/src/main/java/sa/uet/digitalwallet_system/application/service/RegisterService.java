package sa.uet.digitalwallet_system.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import sa.uet.digitalwallet_system.application.port.in.RegisterCommand;
import sa.uet.digitalwallet_system.application.port.in.RegisterUseCase;
import sa.uet.digitalwallet_system.application.port.out.*;
import sa.uet.digitalwallet_system.domain.exception.DuplicateUserException;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
@RequiredArgsConstructor
public class RegisterService implements RegisterUseCase {

    private final SaveUserPort saveUserPort;
    private final SaveWalletPort saveWalletPort;
    private final PasswordEncoderPort passwordEncoderPort;
    private final WalletNumberGenerator walletNumberGenerator;
    private final WalletCreationRetry walletCreationRetry;

    @Override
    public User register(RegisterCommand command) {

        // Hash once, before any transaction: BCrypt is slow and must not hold a DB
        // connection, nor be repeated when a wallet-number collision triggers a retry.
        String passwordHash = passwordEncoderPort.encode(command.getPassword());

        return walletCreationRetry.execute(
                "VND", () -> registerOnce(command, passwordHash)
        );
    }

    private User registerOnce(RegisterCommand command, String passwordHash) {

        if (saveUserPort.existsByUsername(command.getUsername())) {
            throw new DuplicateUserException("username");
        }

        if (saveUserPort.existsByEmail(command.getEmail())) {
            throw new DuplicateUserException("email");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        User user = User.builder()
                .username(command.getUsername())
                .passwordHash(passwordHash)
                .fullName(command.getFullName())
                .email(command.getEmail())
                .role("ROLE_USER")
                .createdAt(now)
                .build();

        User savedUser = saveUserPort.save(user);

        Wallet wallet = Wallet.builder()
                .userId(savedUser.getId())
                .walletNumber(walletNumberGenerator.generate())
                .balance(0L)
                .currency("VND")
                .isDefault(true)
                .status("ACTIVE")
                .version(0L)
                .createdAt(now)
                .updatedAt(now)
                .build();

        saveWalletPort.save(wallet);

        return savedUser;
    }
}