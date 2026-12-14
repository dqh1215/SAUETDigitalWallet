package sa.uet.digitalwallet_system.adapter.in.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import sa.uet.digitalwallet_system.domain.exception.WalletNotFoundException;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.User;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = TransactionController.class, properties = {
        "app.jwt.secret=wallet-selection-test-signing-key-2026", "app.jwt.expiration-ms=86400000"
})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenGenerator.class, GlobalExceptionHandler.class})
class TransactionWalletSelectionEndpointTest {

    private static final String BANK_BODY = "{\"linkedBankAccountId\":501,\"amount\":250}";

    @Autowired WebApplicationContext context;
    @Autowired JwtTokenGenerator tokenGenerator;
    @MockitoBean GetWalletUseCase getWalletUseCase;
    @MockitoBean GetTransactionsUseCase getTransactionsUseCase;
    @MockitoBean IdempotentTransactionUseCase useCase;
    MockMvc mvc;

    private final Transaction tx = Transaction.builder().id(7L).referenceCode("ref-7").amount(250L).build();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(getWalletUseCase.getWallet(99L, null)).thenReturn(wallet(10L, "VND"));
        when(getWalletUseCase.getWallet(99L, 20L)).thenReturn(wallet(20L, "USD"));
        when(getWalletUseCase.getWallet(99L, 30L)).thenThrow(new WalletNotFoundException());
        when(useCase.topup(anyLong(), anyString(), any())).thenReturn(IdempotentResult.fresh(tx));
        when(useCase.withdraw(anyLong(), anyString(), any())).thenReturn(IdempotentResult.fresh(tx));
        when(useCase.transfer(anyLong(), anyString(), any())).thenReturn(IdempotentResult.fresh(tx));
    }

    @Test
    void withoutWalletIdUsesDefaultWallet() throws Exception {
        send("/api/v1/transactions/topup", BANK_BODY).andExpect(status().isOk());
        var cmd = ArgumentCaptor.forClass(TopupCommand.class);
        verify(useCase).topup(eq(99L), anyString(), cmd.capture());
        assertEquals(10L, cmd.getValue().getWalletId());
    }

    @Test
    void topupUsesSelectedWallet() throws Exception {
        send("/api/v1/transactions/topup?walletId=20", BANK_BODY).andExpect(status().isOk());
        var cmd = ArgumentCaptor.forClass(TopupCommand.class);
        verify(useCase).topup(eq(99L), anyString(), cmd.capture());
        assertEquals(20L, cmd.getValue().getWalletId());
    }

    @Test
    void withdrawUsesSelectedWallet() throws Exception {
        send("/api/v1/transactions/withdraw?walletId=20", BANK_BODY).andExpect(status().isOk());
        var cmd = ArgumentCaptor.forClass(WithdrawCommand.class);
        verify(useCase).withdraw(eq(99L), anyString(), cmd.capture());
        assertEquals(20L, cmd.getValue().getWalletId());
    }

    @Test
    void transferUsesSelectedWalletAsSource() throws Exception {
        send("/api/v1/transactions/transfer?walletId=20", "{\"targetWalletNumber\":\"WAL40\",\"amount\":250}")
                .andExpect(status().isOk());
        var cmd = ArgumentCaptor.forClass(TransferCommand.class);
        verify(useCase).transfer(eq(99L), anyString(), cmd.capture());
        assertEquals(20L, cmd.getValue().getSourceWalletId());
    }

    @Test
    void walletOfAnotherUserReturns404WithoutExecuting() throws Exception {
        send("/api/v1/transactions/withdraw?walletId=30", BANK_BODY).andExpect(status().isNotFound());
        send("/api/v1/transactions/transfer?walletId=30", "{\"targetWalletNumber\":\"WAL40\",\"amount\":250}")
                .andExpect(status().isNotFound());
        verifyNoInteractions(useCase);
    }

    @Test
    void nonNumericWalletIdReturns400() throws Exception {
        send("/api/v1/transactions/topup?walletId=abc", BANK_BODY).andExpect(status().isBadRequest());
        verifyNoInteractions(useCase);
    }

    @Test
    void historyIsReadForSelectedWallet() throws Exception {
        when(getTransactionsUseCase.getTransactionPage(20L, null, 20)).thenReturn(new TransactionPage(List.of(tx), null));
        mvc.perform(get("/api/v1/transactions?walletId=20").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].referenceCode").value("ref-7"));
        verify(getTransactionsUseCase).getTransactionPage(20L, null, 20);
    }

    @Test
    void historyOfAnotherUsersWalletReturns404() throws Exception {
        mvc.perform(get("/api/v1/transactions?walletId=30").header("Authorization", "Bearer " + token()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(getTransactionsUseCase);
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + token())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(body));
    }

    private Wallet wallet(Long id, String currency) {
        return Wallet.builder().id(id).userId(99L).walletNumber("WAL" + id)
                .currency(currency).balance(1000L).status("ACTIVE").build();
    }

    private String token() {
        return tokenGenerator.generateToken(User.builder().id(99L).username("select-user").role("ROLE_USER").build());
    }
}
