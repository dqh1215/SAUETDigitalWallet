package sa.uet.digitalwallet_system.adapter.in.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import sa.uet.digitalwallet_system.adapter.in.security.JwtAuthenticationFilter;
import sa.uet.digitalwallet_system.adapter.in.security.SecurityConfig;
import sa.uet.digitalwallet_system.adapter.in.web.controller.TransactionController;
import sa.uet.digitalwallet_system.adapter.in.web.handler.GlobalExceptionHandler;
import sa.uet.digitalwallet_system.adapter.out.persistence.TransactionPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.entity.TransactionJpaEntity;
import sa.uet.digitalwallet_system.adapter.out.persistence.mapper.TransactionEntityMapper;
import sa.uet.digitalwallet_system.adapter.out.persistence.repository.TransactionRepository;
import sa.uet.digitalwallet_system.adapter.out.security.JwtTokenGenerator;
import sa.uet.digitalwallet_system.application.port.in.GetWalletUseCase;
import sa.uet.digitalwallet_system.application.port.out.*;
import sa.uet.digitalwallet_system.application.service.TransactionService;
import sa.uet.digitalwallet_system.domain.exception.WalletNotFoundException;
import sa.uet.digitalwallet_system.domain.model.*;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = TransactionController.class, properties = {
        "app.jwt.secret=get-transactions-test-signing-key-2026", "app.jwt.expiration-ms=86400000"
})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtTokenGenerator.class,
        TransactionService.class, TransactionPersistenceAdapter.class, GlobalExceptionHandler.class})
class GetTransactionsEndpointTest {
    private static final String PATH = "/api/v1/transactions";
    @Autowired WebApplicationContext context;
    @Autowired JwtTokenGenerator tokenGenerator;
    @MockitoBean GetWalletUseCase getWalletUseCase;
    @MockitoBean LoadWalletPort loadWalletPort;
    @MockitoBean WalletBalancePort walletBalancePort;
    @MockitoBean sa.uet.digitalwallet_system.application.port.in.IdempotentTransactionUseCase idempotentTransactionUseCase;
    @MockitoBean LoadLinkedBankPort loadLinkedBankPort;
    @MockitoBean TransactionRepository repository;
    @MockitoBean TransactionEntityMapper mapper;
    MockMvc mvc;

    @BeforeEach void setUp() { mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build(); }

    @Test void returnsTransactionsForAuthenticatedWallet() throws Exception {
        stubWallet(99, 10);
        TransactionJpaEntity first = new TransactionJpaEntity(); first.setId(101L);
        TransactionJpaEntity second = new TransactionJpaEntity(); second.setId(100L);
        when(repository.findPageByWalletId(eq(10L), any(), any(), anyInt())).thenReturn(List.of(first, second));
        when(mapper.toDomain(first)).thenReturn(Transaction.builder().id(101L).type("TOPUP")
                .targetWalletId(10L).amount(250L).referenceCode("ref-101")
                .createdAt(LocalDateTime.of(2026, 10, 28, 12, 0)).build());
        when(mapper.toDomain(second)).thenReturn(Transaction.builder().id(100L).type("TRANSFER")
                .sourceWalletId(10L).targetWalletId(20L).amount(100L).referenceCode("ref-100")
                .createdAt(LocalDateTime.of(2026, 10, 27, 12, 0)).build());

        request(token(99)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].id").value(101))
                .andExpect(jsonPath("$.data.items[0].type").value("TOPUP"))
                .andExpect(jsonPath("$.data.items[1].id").value(100))
                .andExpect(jsonPath("$.data.items[1].type").value("TRANSFER"));
        verify(repository).findPageByWalletId(eq(10L), any(), any(), anyInt());
        verify(repository, never()).save(any());
    }

    @Test void emptyHistoryReturnsEmptyArray() throws Exception {
        stubWallet(99, 10);
        when(repository.findPageByWalletId(eq(10L), any(), any(), anyInt())).thenReturn(List.of());
        request(token(99)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items.length()").value(0));
    }

    @Test void secondUserQueriesOnlyOwnWallet() throws Exception {
        stubWallet(100, 20);
        when(repository.findPageByWalletId(eq(20L), any(), any(), anyInt())).thenReturn(List.of());
        request(token(100)).andExpect(status().isOk());
        verify(repository).findPageByWalletId(eq(20L), any(), any(), anyInt());
        verify(repository, never()).findPageByWalletId(eq(10L), any(), any(), anyInt());
    }

    @Test void firstPageFetchesOneExtraRowAndReturnsCursorWhenMoreExist() throws Exception {
        stubWallet(99, 10);
        stubRows(10L, tx(103, 3), tx(102, 2), tx(101, 1));
        mvc.perform(get(PATH + "?limit=2").header("Authorization", "Bearer " + token(99)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[1].id").value(102))
                .andExpect(jsonPath("$.data.hasMore").value(true))
                .andExpect(jsonPath("$.data.nextCursor").isNotEmpty());
        verify(repository).findPageByWalletId(eq(10L), eq(TransactionCursor.START.createdAt()),
                eq(Long.MAX_VALUE), eq(3));
    }

    @Test void lastPageHasNoCursor() throws Exception {
        stubWallet(99, 10);
        stubRows(10L, tx(102, 2), tx(101, 1));
        mvc.perform(get(PATH + "?limit=2").header("Authorization", "Bearer " + token(99)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.nextCursor").doesNotExist());
    }

    @Test void cursorIsDecodedIntoKeysetPosition() throws Exception {
        stubWallet(99, 10);
        stubRows(10L);
        LocalDateTime at = LocalDateTime.of(2026, 12, 14, 9, 30, 15, 123_000_000);
        String cursor = sa.uet.digitalwallet_system.adapter.in.web.support.TransactionCursorCodec
                .encode(new TransactionCursor(at, 102L));
        mvc.perform(get(PATH + "?cursor=" + cursor).header("Authorization", "Bearer " + token(99)))
                .andExpect(status().isOk());
        verify(repository).findPageByWalletId(10L, at, 102L, 21);
    }

    @Test void invalidCursorReturns400WithoutQuery() throws Exception {
        mvc.perform(get(PATH + "?cursor=not-a-cursor").header("Authorization", "Bearer " + token(99)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid cursor"));
        verifyNoInteractions(getWalletUseCase, repository);
    }

    @Test void outOfRangeLimitReturns400WithoutQuery() throws Exception {
        stubWallet(99, 10);
        for (String limit : new String[]{"0", "101", "-5", "abc"}) {
            mvc.perform(get(PATH + "?limit=" + limit).header("Authorization", "Bearer " + token(99)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
    }

    @Test void missingTokenReturns401WithoutQuery() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        verifyNoInteractions(getWalletUseCase, repository, mapper);
    }

    @Test void invalidTokenReturns401WithoutQuery() throws Exception {
        request("invalid.jwt.token").andExpect(status().isUnauthorized());
        verifyNoInteractions(getWalletUseCase, repository, mapper);
    }

    @Test void missingWalletReturns404WithoutQuery() throws Exception {
        when(getWalletUseCase.getWallet(99L, null)).thenThrow(new WalletNotFoundException());
        request(token(99)).andExpect(status().isNotFound());
        verifyNoInteractions(repository, mapper);
    }

    @Test void repositoryFailureReturns500() throws Exception {
        stubWallet(99, 10);
        when(repository.findPageByWalletId(eq(10L), any(), any(), anyInt())).thenThrow(new IllegalStateException("Storage unavailable"));
        request(token(99)).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500));
    }

    private org.springframework.test.web.servlet.ResultActions request(String jwt) throws Exception {
        return mvc.perform(get(PATH).header("Authorization", "Bearer " + jwt));
    }

    private String token(long userId) { return tokenGenerator.generateToken(User.builder().id(userId)
            .username("history-user-" + userId).role("ROLE_USER").build()); }

    private void stubWallet(long userId, long walletId) {
        when(getWalletUseCase.getWallet(userId, null)).thenReturn(Wallet.builder().id(walletId)
                .userId(userId).walletNumber("WAL" + walletId).balance(0L).status("ACTIVE").build());
    }

    private Transaction tx(long id, int minute) {
        return Transaction.builder().id(id).type("TOPUP").targetWalletId(10L).amount(1L)
                .referenceCode("ref-" + id).createdAt(LocalDateTime.of(2026, 12, 14, 9, minute)).build();
    }

    private void stubRows(long walletId, Transaction... rows) {
        List<TransactionJpaEntity> entities = new java.util.ArrayList<>();
        for (Transaction t : rows) {
            TransactionJpaEntity e = new TransactionJpaEntity();
            e.setId(t.getId());
            entities.add(e);
            when(mapper.toDomain(e)).thenReturn(t);
        }
        when(repository.findPageByWalletId(eq(walletId), any(), any(), anyInt())).thenReturn(entities);
    }
}
