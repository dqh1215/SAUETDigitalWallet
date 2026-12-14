package sa.uet.digitalwallet_system.adapter.in.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import sa.uet.digitalwallet_system.adapter.in.security.JwtAuthenticationFilter;
import sa.uet.digitalwallet_system.adapter.in.security.SecurityConfig;
import sa.uet.digitalwallet_system.adapter.in.web.controller.TransactionController;
import sa.uet.digitalwallet_system.adapter.in.web.handler.GlobalExceptionHandler;
import sa.uet.digitalwallet_system.adapter.out.security.JwtTokenGenerator;
import sa.uet.digitalwallet_system.application.port.in.GetWalletUseCase;
import sa.uet.digitalwallet_system.application.port.out.*;
import sa.uet.digitalwallet_system.application.service.TransactionService;
import sa.uet.digitalwallet_system.application.service.idempotency.*;
import sa.uet.digitalwallet_system.domain.model.*;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = TransactionController.class, properties = {
        "app.jwt.secret=withdraw-endpoint-test-signing-key-2026", "app.jwt.expiration-ms=86400000"
})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenGenerator.class,
        TransactionService.class, GlobalExceptionHandler.class,
        IdempotentTransactionFacade.class, RetryingExecutor.class, IdempotentTxExecutor.class,
        IdempotencyReplayReader.class})
class WithdrawEndpointTest {
    private static final String PATH = "/api/v1/transactions/withdraw";
    private static final String BODY = "{\"linkedBankAccountId\":501,\"amount\":250,\"description\":\"Rut tien\"}";
    @Autowired WebApplicationContext context;
    @Autowired JwtTokenGenerator tokenGenerator;
    @MockitoBean GetWalletUseCase getWalletUseCase;
    @MockitoBean LoadWalletPort loadWalletPort;
    @MockitoBean WalletBalancePort walletBalancePort;
    @MockitoBean IdempotencyPort idempotencyPort;
    @MockitoBean LoadLinkedBankPort loadLinkedBankPort;
    @MockitoBean SaveTransactionPort saveTransactionPort;
    @MockitoBean LoadTransactionPort loadTransactionPort;
    MockMvc mvc;

    @BeforeEach void setUp() {
        IdempotencyStubs.acceptAll(idempotencyPort); mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build(); }

    @Test void successfulWithdrawDebitsWalletAndCreatesLedgerEntry() throws Exception {
        stub(1000, "ACTIVE", "ACTIVE");
        request(BODY, token()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.message").value("Withdraw successful"))
                .andExpect(jsonPath("$.data.type").value("WITHDRAW"))
                .andExpect(jsonPath("$.data.sourceWalletId").value(10))
                .andExpect(jsonPath("$.data.linkedBankAccountId").value(501))
                .andExpect(jsonPath("$.data.amount").value(250));
        verify(walletBalancePort).debit(10L, 250L);
        var tx = org.mockito.ArgumentCaptor.forClass(Transaction.class);
        verify(saveTransactionPort).save(tx.capture());
        assertEquals("WITHDRAW", tx.getValue().getType());
        assertEquals(10L, tx.getValue().getSourceWalletId());
        assertNull(tx.getValue().getTargetWalletId());
    }

    @Test void fullBalanceCanBeWithdrawn() throws Exception {
        stub(250, "ACTIVE", "ACTIVE");
        request(BODY, token()).andExpect(status().isOk());
        verify(walletBalancePort).debit(10L, 250L);
    }

    @Test void insufficientBalanceReturns400WithoutWrites() throws Exception {
        stub(249, "ACTIVE", "ACTIVE");
        request(BODY, token()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsStringIgnoringCase("balance")));
        verify(walletBalancePort).debit(10L, 250L);
        verifyNoInteractions(saveTransactionPort);
    }

    @Test void missingBankIdReturns400() throws Exception {
        request("{\"amount\":250}", token()).andExpect(status().isBadRequest());
        noBusinessCalls();
    }

    @Test void zeroAmountReturns400() throws Exception {
        request("{\"linkedBankAccountId\":501,\"amount\":0}", token()).andExpect(status().isBadRequest());
        noBusinessCalls();
    }

    @Test void amountAboveMaximumReturns400() throws Exception {
        request("{\"linkedBankAccountId\":501,\"amount\":1000000000001}", token()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").value("Amount must not exceed 1000000000000"));
        noBusinessCalls();
    }

    @Test void missingAmountReturns400() throws Exception {
        request("{\"linkedBankAccountId\":501}", token()).andExpect(status().isBadRequest());
        noBusinessCalls();
    }

    @Test void missingTokenReturns401() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        noBusinessCalls();
    }

    @Test void invalidTokenReturns401() throws Exception {
        request(BODY, "invalid.jwt.token").andExpect(status().isUnauthorized());
        noBusinessCalls();
    }

    @Test void inactiveWalletReturns400WithoutWrites() throws Exception {
        stub(1000, "INACTIVE", "ACTIVE");
        request(BODY, token()).andExpect(status().isBadRequest());
        verifyNoInteractions(walletBalancePort, saveTransactionPort);
    }

    @Test void foreignBankReturns404WithoutWrites() throws Exception {
        stub(1000, "ACTIVE", null);
        request(BODY, token()).andExpect(status().isNotFound());
        verify(loadLinkedBankPort).loadByIdAndWalletId(501L, 10L);
        verifyNoInteractions(walletBalancePort, saveTransactionPort);
    }

    @Test void unlinkedBankMustNotBeUsableForWithdraw() throws Exception {
        stub(1000, "ACTIVE", "UNLINKED");
        int actual = request(BODY, token()).andReturn().getResponse().getStatus();
        assertEquals(400, actual);
        verifyNoInteractions(walletBalancePort, saveTransactionPort);
    }

    private org.springframework.test.web.servlet.ResultActions request(String body, String jwt) throws Exception {
        return mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + jwt)
                .header("Idempotency-Key", java.util.UUID.randomUUID().toString()).content(body));
    }

    private String token() { return tokenGenerator.generateToken(User.builder().id(99L)
            .username("withdraw-user").role("ROLE_USER").build()); }

    private void stub(long balance, String walletStatus, String bankStatus) {
        Wallet wallet = Wallet.builder().id(10L).userId(99L).walletNumber("WAL10")
                .balance(balance).status(walletStatus).build();
        when(getWalletUseCase.getWallet(99L, null)).thenReturn(wallet);
        when(loadWalletPort.loadById(10L)).thenReturn(Optional.of(wallet));
        when(loadLinkedBankPort.loadByIdAndWalletId(501L, 10L)).thenReturn(bankStatus == null
                ? Optional.empty() : Optional.of(LinkedBankAccount.builder()
                .id(501L).walletId(10L).status(bankStatus).build()));
        when(saveTransactionPort.save(any(Transaction.class))).thenAnswer(call -> call.getArgument(0));
        BalancePortStubs.simulate(walletBalancePort, wallet);
    }

    private void noBusinessCalls() { verifyNoInteractions(getWalletUseCase, loadWalletPort,
            walletBalancePort, loadLinkedBankPort, saveTransactionPort, loadTransactionPort); }
}
