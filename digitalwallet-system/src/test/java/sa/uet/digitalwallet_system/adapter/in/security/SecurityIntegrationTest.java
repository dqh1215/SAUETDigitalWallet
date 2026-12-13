package sa.uet.digitalwallet_system.adapter.in.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.LoginRequest;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.RegisterRequest;
import sa.uet.digitalwallet_system.adapter.out.persistence.IdempotencyPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.LinkedBankPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.TransactionPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.UserPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.WalletBalanceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.WalletPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.security.JwtTokenGenerator;
import sa.uet.digitalwallet_system.application.port.in.LoginCommand;
import sa.uet.digitalwallet_system.application.port.in.LoginUseCase;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.autoconfigure.exclude="
        + "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration,"
        + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@AutoConfigureMockMvc
class SecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private JwtTokenGenerator jwtTokenGenerator;

    @Autowired(required = false)
    private UserDetailsService userDetailsService;

    @Autowired(required = false)
    private InMemoryUserDetailsManager inMemoryUserDetailsManager;

    @MockitoBean
    private LoginUseCase loginUseCase;

    @MockitoBean
    private UserPersistenceAdapter userPersistenceAdapter;

    @MockitoBean
    private WalletPersistenceAdapter walletPersistenceAdapter;

    @MockitoBean
    private LinkedBankPersistenceAdapter linkedBankPersistenceAdapter;

    @MockitoBean
    private TransactionPersistenceAdapter transactionPersistenceAdapter;

    @MockitoBean
    private WalletBalanceAdapter walletBalanceAdapter;

    @MockitoBean
    private IdempotencyPersistenceAdapter idempotencyPersistenceAdapter;

    @MockitoBean
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("UserDetailsService and InMemoryUserDetailsManager beans must not be created")
    void defaultUserDetailsServiceBeans_ShouldNotExist() {
        assertNull(userDetailsService, "UserDetailsService bean must not exist");
        assertNull(inMemoryUserDetailsManager, "InMemoryUserDetailsManager bean must not exist");
    }

    @Test
    @DisplayName("Protected endpoint without token should return 401 Unauthorized")
    void protectedEndpoint_WithoutToken_Returns401() throws Exception {
        mockMvc.perform(get("/api/v1/wallets/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    @DisplayName("Protected endpoint with invalid JWT should return 401 Unauthorized")
    void protectedEndpoint_WithInvalidJwt_Returns401() throws Exception {
        mockMvc.perform(get("/api/v1/wallets/me")
                        .header("Authorization", "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    @DisplayName("Protected endpoint with valid JWT should return 200 OK")
    void protectedEndpoint_WithValidJwt_Returns200() throws Exception {
        User user = User.builder()
                .id(99L)
                .username("testuser")
                .role("ROLE_USER")
                .build();
        String validToken = jwtTokenGenerator.generateToken(user);

        Wallet mockWallet = Wallet.builder()
                .id(1L)
                .userId(99L)
                .walletNumber("W123456789")
                .balance(500000L)
                .currency("VND")
                .isDefault(true)
                .status("ACTIVE")
                .createdAt(LocalDateTime.now())
                .build();

        when(walletPersistenceAdapter.loadDefaultByUserId(99L)).thenReturn(Optional.of(mockWallet));

        mockMvc.perform(get("/api/v1/wallets/me")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data.walletNumber").value("W123456789"))
                .andExpect(jsonPath("$.data.balance").value(500000))
                .andExpect(jsonPath("$.data.currency").value("VND"))
                .andExpect(jsonPath("$.data.isDefault").value(true));
    }

    @Test
    void walletAndBankEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/wallets")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/wallets/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/wallets")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"USD\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/linked-banks").param("walletId", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Public endpoint POST /api/v1/auth/login is accessible without JWT")
    void publicLoginEndpoint_IsAccessibleWithoutToken() throws Exception {
        when(loginUseCase.login(any(LoginCommand.class))).thenReturn("mocked.jwt.token");

        LoginRequest request = new LoginRequest();
        request.setUsername("testuser");
        request.setPassword("password123");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data.accessToken").value("mocked.jwt.token"))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"));
    }

    @Test
    void publicRegistrationCreatesDefaultWalletForSavedUser() throws Exception {
        User registeredUser = User.builder()
                .id(1L)
                .username("newuser")
                .fullName("New User")
                .email("new@example.com")
                .role("ROLE_USER")
                .createdAt(LocalDateTime.now())
                .build();

        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(userPersistenceAdapter.save(any(User.class))).thenReturn(registeredUser);

        RegisterRequest request = new RegisterRequest();
        request.setUsername("newuser");
        request.setPassword("password123");
        request.setFullName("New User");
        request.setEmail("new@example.com");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(201))
                .andExpect(jsonPath("$.data.username").value("newuser"));
        verify(walletPersistenceAdapter).save(argThat(wallet ->
                registeredUser.getId().equals(wallet.getUserId())
                        && "VND".equals(wallet.getCurrency())
                        && Boolean.TRUE.equals(wallet.getIsDefault())
                        && Long.valueOf(0).equals(wallet.getBalance())));
    }

    @Test
    @DisplayName("OpenAPI / Swagger endpoint is accessible without JWT")
    void swaggerEndpoints_AreAccessibleWithoutToken() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("openapi")));
    }
}
