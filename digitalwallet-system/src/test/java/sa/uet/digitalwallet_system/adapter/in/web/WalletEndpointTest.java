package sa.uet.digitalwallet_system.adapter.in.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.context.WebApplicationContext;
import sa.uet.digitalwallet_system.adapter.in.security.JwtAuthenticationFilter;
import sa.uet.digitalwallet_system.adapter.in.security.SecurityConfig;
import sa.uet.digitalwallet_system.adapter.in.web.controller.WalletController;
import sa.uet.digitalwallet_system.adapter.out.security.JwtTokenGenerator;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.application.service.WalletCreationRetry;
import sa.uet.digitalwallet_system.application.service.WalletNumberGenerator;
import sa.uet.digitalwallet_system.application.service.WalletService;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = WalletController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenGenerator.class,
        WalletService.class, WalletNumberGenerator.class, WalletCreationRetry.class})
class WalletEndpointTest {
    private static final String ENDPOINT = "/api/v1/wallets";
    private static final long USER_ID = 99L;
    private static final Wallet VND = Wallet.builder().id(10L).userId(USER_ID)
            .walletNumber("100000000010").currency("VND").isDefault(true)
            .balance(125000L).status("ACTIVE").build();
    private static final Wallet USD = Wallet.builder().id(11L).userId(USER_ID)
            .walletNumber("100000000011").currency("USD").isDefault(false)
            .balance(725L).status("ACTIVE").build();

    @Autowired private WebApplicationContext context;
    @Autowired private JwtTokenGenerator tokenGenerator;
    @MockitoBean private LoadWalletPort loadWalletPort;
    @MockitoBean private SaveWalletPort saveWalletPort;
    @MockitoBean private PlatformTransactionManager transactionManager;
    private MockMvc mvc;

    @BeforeEach
    void setupMvc() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void returnsDefaultVndWalletFromLegacyPath() throws Exception {
        when(loadWalletPort.loadDefaultByUserId(USER_ID)).thenReturn(Optional.of(VND));

        mvc.perform(get(ENDPOINT + "/me").header("Authorization", tokenFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(10))
                .andExpect(jsonPath("$.data.balance").value(125000))
                .andExpect(jsonPath("$.data.currency").value("VND"))
                .andExpect(jsonPath("$.data.isDefault").value(true));
    }

    @Test
    void returnsAuthenticatedUsersWalletsInDefaultFirstOrder() throws Exception {
        when(loadWalletPort.loadAllByUserId(USER_ID)).thenReturn(List.of(USD, VND));

        mvc.perform(get(ENDPOINT).header("Authorization", tokenFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(10))
                .andExpect(jsonPath("$.data[0].isDefault").value(true))
                .andExpect(jsonPath("$.data[1].id").value(11))
                .andExpect(jsonPath("$.data[1].userId").value(USER_ID))
                .andExpect(jsonPath("$.data[1].currency").value("USD"))
                .andExpect(jsonPath("$.data[1].balance").value(725))
                .andExpect(jsonPath("$.data[1].isDefault").value(false));
    }

    @Test
    void onlyOwnerCanGetWalletById() throws Exception {
        when(loadWalletPort.loadByIdAndUserId(11L, USER_ID)).thenReturn(Optional.of(USD));

        mvc.perform(get(ENDPOINT + "/11").header("Authorization", tokenFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.walletNumber").value("100000000011"));
        mvc.perform(get(ENDPOINT + "/11").header("Authorization", tokenFor(100L)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Wallet not found"));

        verify(loadWalletPort).loadByIdAndUserId(11L, 100L);
    }

    @Test
    void createsUsdWalletWithZeroBalance() throws Exception {
        stubDefaultWalletAndTransaction();
        when(saveWalletPort.save(any())).thenAnswer(invocation ->
                invocation.<Wallet>getArgument(0).withId(11L));

        mvc.perform(post(ENDPOINT).header("Authorization", tokenFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"USD\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(201))
                .andExpect(jsonPath("$.data.userId").value(USER_ID))
                .andExpect(jsonPath("$.data.currency").value("USD"))
                .andExpect(jsonPath("$.data.balance").value(0))
                .andExpect(jsonPath("$.data.isDefault").value(false))
                .andExpect(jsonPath("$.data.walletNumber").isString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"VND", "USD"})
    void returns409ForDuplicateCurrency(String currency) throws Exception {
        stubDefaultWalletAndTransaction();
        when(loadWalletPort.existsByUserIdAndCurrency(USER_ID, currency)).thenReturn(true);

        mvc.perform(post(ENDPOINT).header("Authorization", tokenFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currency\":\"%s\"}".formatted(currency)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Wallet already exists for currency: " + currency));
        verifyNoInteractions(saveWalletPort);
    }

    @Test
    void returns409WhenTheDatabaseRejectsAnInsertForTheSameCurrency() throws Exception {
        stubDefaultWalletAndTransaction();
        when(saveWalletPort.save(any())).thenThrow(new DataIntegrityViolationException("Insert failed",
                new SQLException("Duplicate entry '99-USD' for key 'wallets.uq_wallets_user_currency'",
                        "23000", 1062)));

        mvc.perform(post(ENDPOINT).header("Authorization", tokenFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"USD\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Wallet already exists for currency: USD"));

        verify(saveWalletPort).save(any());
        verify(transactionManager).rollback(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"currency\":\"EUR\"}", "{\"currency\":\"\"}", "{\"currency\":"})
    void returns400ForUnsupportedCurrencyAndInvalidRequests(String body) throws Exception {
        mvc.perform(post(ENDPOINT).header("Authorization", tokenFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(loadWalletPort, saveWalletPort);
    }

    private void stubDefaultWalletAndTransaction() {
        when(loadWalletPort.loadDefaultByUserId(USER_ID)).thenReturn(Optional.of(VND));
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    private String tokenFor(long userId) {
        return "Bearer " + tokenGenerator.generateToken(User.builder()
                .id(userId).username("wallet-user-" + userId).role("ROLE_USER").build());
    }
}
