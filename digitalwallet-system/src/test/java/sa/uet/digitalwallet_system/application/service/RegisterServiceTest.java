package sa.uet.digitalwallet_system.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import sa.uet.digitalwallet_system.application.port.in.RegisterCommand;
import sa.uet.digitalwallet_system.application.port.out.PasswordEncoderPort;
import sa.uet.digitalwallet_system.application.port.out.SaveUserPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateUserException;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RegisterServiceTest {

    @Mock
    private SaveUserPort saveUserPort;

    @Mock
    private SaveWalletPort saveWalletPort;

    @Mock
    private PasswordEncoderPort passwordEncoderPort;

    @Mock
    private WalletNumberGenerator walletNumberGenerator;

    @Mock
    private WalletCreationRetry walletCreationRetry;

    @InjectMocks
    private RegisterService registerService;

    private RegisterCommand command;

    @BeforeEach
    void setUp() {
        command = new RegisterCommand("john_doe", "password123", "John Doe", "john@example.com");
        lenient().when(walletCreationRetry.execute(eq("VND"), any())).thenAnswer(invocation ->
                invocation.<Supplier<User>>getArgument(1).get());
    }

    @Test
    void passwordIsHashedOnceEvenWhenWalletCreationIsRetried() {
        when(passwordEncoderPort.encode("password123")).thenReturn("hashed_pw");
        when(walletNumberGenerator.generate()).thenReturn("111111111111", "222222222222");
        when(saveUserPort.save(any(User.class))).thenReturn(User.builder().id(1L).build());
        // Simulate WalletCreationRetry running the operation twice (first attempt collided).
        when(walletCreationRetry.execute(eq("VND"), any())).thenAnswer(invocation -> {
            Supplier<User> op = invocation.getArgument(1);
            op.get();
            return op.get();
        });

        registerService.register(command);

        verify(passwordEncoderPort, times(1)).encode("password123");
        verify(saveUserPort, times(2)).save(argThat(u -> "hashed_pw".equals(u.getPasswordHash())));
    }

    @Test
    void register_Success() {
        when(passwordEncoderPort.encode("password123")).thenReturn("hashed_pw");
        when(walletNumberGenerator.generate()).thenReturn("123456789012");

        User savedUser = User.builder()
                .id(1L)
                .username("john_doe")
                .passwordHash("hashed_pw")
                .fullName("John Doe")
                .email("john@example.com")
                .role("ROLE_USER")
                .createdAt(LocalDateTime.now())
                .build();

        when(saveUserPort.save(any(User.class))).thenReturn(savedUser);
        User result = registerService.register(command);

        assertNotNull(result);
        assertEquals(1L, result.getId());
        assertEquals("john_doe", result.getUsername());
        ArgumentCaptor<Wallet> walletCaptor = ArgumentCaptor.forClass(Wallet.class);
        var saveOrder = inOrder(saveUserPort, saveWalletPort);
        saveOrder.verify(saveUserPort).save(any(User.class));
        saveOrder.verify(saveWalletPort).save(walletCaptor.capture());
        Wallet wallet = walletCaptor.getValue();
        assertAll(
                () -> assertEquals(1L, wallet.getUserId()),
                () -> assertEquals("123456789012", wallet.getWalletNumber()),
                () -> assertEquals("VND", wallet.getCurrency()),
                () -> assertTrue(wallet.getIsDefault()),
                () -> assertEquals(0L, wallet.getBalance()),
                () -> assertEquals(0L, wallet.getVersion()),
                () -> assertEquals("ACTIVE", wallet.getStatus()),
                () -> assertNotNull(wallet.getCreatedAt()),
                () -> assertEquals(wallet.getCreatedAt(), wallet.getUpdatedAt()));
    }

    @Test
    void register_DuplicateUsername_ThrowsException() {
        when(saveUserPort.existsByUsername("john_doe")).thenReturn(true);

        DuplicateUserException ex = assertThrows(DuplicateUserException.class, () -> registerService.register(command));
        assertTrue(ex.getMessage().contains("username"));
        verify(saveUserPort, never()).save(any());
        verify(saveWalletPort, never()).save(any());
    }

    @Test
    void register_DuplicateEmail_ThrowsException() {
        when(saveUserPort.existsByEmail("john@example.com")).thenReturn(true);

        DuplicateUserException ex = assertThrows(DuplicateUserException.class, () -> registerService.register(command));
        assertTrue(ex.getMessage().contains("email"));
        verify(saveUserPort, never()).save(any());
        verify(saveWalletPort, never()).save(any());
    }
}
