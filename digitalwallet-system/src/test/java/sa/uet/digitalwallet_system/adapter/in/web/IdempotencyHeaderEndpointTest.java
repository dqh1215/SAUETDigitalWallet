package sa.uet.digitalwallet_system.adapter.in.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import sa.uet.digitalwallet_system.adapter.in.security.JwtAuthenticationFilter;
import sa.uet.digitalwallet_system.adapter.in.security.SecurityConfig;
import sa.uet.digitalwallet_system.adapter.in.web.controller.TransactionController;
import sa.uet.digitalwallet_system.adapter.in.web.handler.GlobalExceptionHandler;
import sa.uet.digitalwallet_system.adapter.out.security.JwtTokenGenerator;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyKeyReuseException;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyRequestInProgressException;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = TransactionController.class, properties = {
        "app.jwt.secret=idempotency-header-test-signing-key-2026", "app.jwt.expiration-ms=86400000"
})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenGenerator.class, GlobalExceptionHandler.class})
class IdempotencyHeaderEndpointTest {

    private static final String KEY = "3f1c2b8e-6a4d-4e7f-9b21-0c5d8a7e6f10";
    private static final String TOPUP_BODY = "{\"linkedBankAccountId\":501,\"amount\":250}";

    @Autowired WebApplicationContext context;
    @Autowired JwtTokenGenerator tokenGenerator;
    @MockitoBean GetWalletUseCase getWalletUseCase;
    @MockitoBean GetTransactionsUseCase getTransactionsUseCase;
    @MockitoBean IdempotentTransactionUseCase useCase;
    MockMvc mvc;

    private final Transaction tx = Transaction.builder().id(7L).referenceCode("ref-7").type("TOPUP")
            .targetWalletId(10L).linkedBankAccountId(501L).amount(250L).build();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(getWalletUseCase.getWallet(99L, null)).thenReturn(Wallet.builder().id(10L).userId(99L).build());
    }

    @Test
    void missingKeyReturns400WithoutExecuting() throws Exception {
        mvc.perform(post("/api/v1/transactions/topup").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token()).content(TOPUP_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing required header: Idempotency-Key"));
        verifyNoInteractions(useCase);
    }

    @Test
    void nonUuidKeyReturns400WithoutExecuting() throws Exception {
        topup("not-a-uuid").andExpect(status().isBadRequest());
        topup("1-1-1-1-1").andExpect(status().isBadRequest());
        verifyNoInteractions(useCase);
    }

    @Test
    void firstExecutionHasNoReplayHeader() throws Exception {
        when(useCase.topup(eq(99L), eq(KEY), any())).thenReturn(IdempotentResult.fresh(tx));
        topup(KEY).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.data.referenceCode").value("ref-7"));
    }

    @Test
    void replayReturnsSameResultWithReplayHeader() throws Exception {
        when(useCase.topup(eq(99L), eq(KEY), any())).thenReturn(IdempotentResult.replayed(tx));
        topup(KEY).andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.data.referenceCode").value("ref-7"));
    }

    @Test
    void keyReuseWithDifferentBodyReturns422() throws Exception {
        when(useCase.topup(eq(99L), eq(KEY), any())).thenThrow(new IdempotencyKeyReuseException());
        topup(KEY).andExpect(status().isUnprocessableContent());
    }

    @Test
    void inProgressReturns409WithRetryAfter() throws Exception {
        when(useCase.topup(eq(99L), eq(KEY), any())).thenThrow(new IdempotencyRequestInProgressException());
        topup(KEY).andExpect(status().isConflict()).andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void keyIsPassedToWithdrawAndTransfer() throws Exception {
        when(useCase.withdraw(eq(99L), eq(KEY), any())).thenReturn(IdempotentResult.fresh(tx));
        when(useCase.transfer(eq(99L), eq(KEY), any())).thenReturn(IdempotentResult.fresh(tx));
        send("/api/v1/transactions/withdraw", TOPUP_BODY, KEY).andExpect(status().isOk());
        send("/api/v1/transactions/transfer", "{\"targetWalletNumber\":\"WAL20\",\"amount\":250}", KEY)
                .andExpect(status().isOk());
        verify(useCase).withdraw(eq(99L), eq(KEY), any());
        verify(useCase).transfer(eq(99L), eq(KEY), any());
    }

    private ResultActions topup(String key) throws Exception {
        return send("/api/v1/transactions/topup", TOPUP_BODY, key);
    }

    private ResultActions send(String path, String body, String key) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token())
                .header("Idempotency-Key", key)
                .content(body));
    }

    private String token() {
        return tokenGenerator.generateToken(User.builder().id(99L).username("idem-user").role("ROLE_USER").build());
    }
}
