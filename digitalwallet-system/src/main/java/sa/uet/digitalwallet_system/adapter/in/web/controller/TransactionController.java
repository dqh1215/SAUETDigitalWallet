package sa.uet.digitalwallet_system.adapter.in.web.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.TopupRequest;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.TransferRequest;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.WithdrawRequest;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ApiResponse;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ErrorResponse;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.TransactionPageResponse;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.TransactionResponse;
import sa.uet.digitalwallet_system.adapter.in.web.support.TransactionCursorCodec;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transactions")
@RequiredArgsConstructor
@Tag(name = "Transactions", description = "Endpoints for topup, withdraw, transfer, and transaction history")
@SecurityRequirement(name = "bearerAuth")
public class TransactionController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String IDEMPOTENT_REPLAYED_HEADER = "Idempotent-Replayed";

    private final GetWalletUseCase getWalletUseCase;
    private final IdempotentTransactionUseCase idempotentTransactionUseCase;
    private final GetTransactionsUseCase getTransactionsUseCase;

    @PostMapping("/topup")
    @Operation(summary = "Topup wallet", description = "Transfers money from linked bank account to wallet")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Topup successful"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validation failed / Wallet not active",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Same Idempotency-Key still in progress or lock conflict; retry with the same key",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Idempotency-Key reused with a different request",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Wallet or linked bank account not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ApiResponse<TransactionResponse>> topup(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "Wallet to use; defaults to the user's default wallet")
            @RequestParam(name = "walletId", required = false) Long walletId,
            @Parameter(description = "Client-generated UUID; the same key + same body executes only once (24h)", required = true)
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody TopupRequest request) {
        String key = requireUuid(idempotencyKey);
        Wallet wallet = getWalletUseCase.getWallet(userId, walletId);
        TopupCommand command = new TopupCommand(
                wallet.getId(),
                request.getLinkedBankAccountId(),
                request.getAmount(),
                request.getDescription()
        );
        return respond("Topup successful", idempotentTransactionUseCase.topup(userId, key, command));
    }

    @PostMapping("/withdraw")
    @Operation(summary = "Withdraw money", description = "Transfers money from wallet to linked bank account")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Withdraw successful"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validation failed / Wallet not active / Insufficient balance",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Same Idempotency-Key still in progress or lock conflict; retry with the same key",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Idempotency-Key reused with a different request",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Wallet or linked bank account not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ApiResponse<TransactionResponse>> withdraw(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "Wallet to use; defaults to the user's default wallet")
            @RequestParam(name = "walletId", required = false) Long walletId,
            @Parameter(description = "Client-generated UUID; the same key + same body executes only once (24h)", required = true)
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody WithdrawRequest request) {
        String key = requireUuid(idempotencyKey);
        Wallet wallet = getWalletUseCase.getWallet(userId, walletId);
        WithdrawCommand command = new WithdrawCommand(
                wallet.getId(),
                request.getLinkedBankAccountId(),
                request.getAmount(),
                request.getDescription()
        );
        return respond("Withdraw successful", idempotentTransactionUseCase.withdraw(userId, key, command));
    }

    @PostMapping("/transfer")
    @Operation(summary = "Transfer money", description = "Transfers money from caller's wallet to another wallet by wallet number")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Transfer successful"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Validation failed / Wallet not active / Insufficient balance",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "Same Idempotency-Key still in progress or lock conflict; retry with the same key",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "Idempotency-Key reused with a different request",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Source or target wallet not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ApiResponse<TransactionResponse>> transfer(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "Wallet to use; defaults to the user's default wallet")
            @RequestParam(name = "walletId", required = false) Long walletId,
            @Parameter(description = "Client-generated UUID; the same key + same body executes only once (24h)", required = true)
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        String key = requireUuid(idempotencyKey);
        Wallet wallet = getWalletUseCase.getWallet(userId, walletId);
        TransferCommand command = new TransferCommand(
                wallet.getId(),
                request.getTargetWalletNumber(),
                request.getAmount(),
                request.getDescription()
        );
        return respond("Transfer successful", idempotentTransactionUseCase.transfer(userId, key, command));
    }

    @GetMapping
    @Operation(summary = "Get transaction history",
            description = "Inbound and outbound transactions of the selected (or default) wallet, newest first. "
                    + "Cursor-paginated: pass the previous page's nextCursor as cursor to get older entries.")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Transaction history page retrieved"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "Invalid limit or cursor",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "Wallet not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<ApiResponse<TransactionPageResponse>> getTransactions(
            @AuthenticationPrincipal Long userId,
            @Parameter(description = "Wallet to use; defaults to the user's default wallet")
            @RequestParam(name = "walletId", required = false) Long walletId,
            @Parameter(description = "Page size, 1-100")
            @RequestParam(name = "limit", defaultValue = "" + GetTransactionsUseCase.DEFAULT_PAGE_SIZE) int limit,
            @Parameter(description = "nextCursor from the previous page; omit for the first page")
            @RequestParam(name = "cursor", required = false) String cursor) {
        TransactionCursor after = TransactionCursorCodec.decode(cursor);
        Wallet wallet = getWalletUseCase.getWallet(userId, walletId);
        TransactionPage page = getTransactionsUseCase.getTransactionPage(wallet.getId(), after, limit);
        return ResponseEntity.ok(ApiResponse.success(TransactionPageResponse.fromDomain(page)));
    }

    private static String requireUuid(String key) {
        try {
            // Round-trip check rejects non-canonical forms such as "1-1-1-1-1".
            String normalized = UUID.fromString(key.trim()).toString();
            if (!normalized.equalsIgnoreCase(key.trim())) {
                throw new IllegalArgumentException();
            }
            return normalized;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(IDEMPOTENCY_KEY_HEADER + " must be a UUID");
        }
    }

    private static ResponseEntity<ApiResponse<TransactionResponse>> respond(String message, IdempotentResult result) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (result.replayed()) {
            builder.header(IDEMPOTENT_REPLAYED_HEADER, "true");
        }
        return builder.body(ApiResponse.success(message, TransactionResponse.fromDomain(result.transaction())));
    }
}
