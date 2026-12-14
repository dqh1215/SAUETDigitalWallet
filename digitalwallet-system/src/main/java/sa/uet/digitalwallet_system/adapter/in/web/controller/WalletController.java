package sa.uet.digitalwallet_system.adapter.in.web.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import sa.uet.digitalwallet_system.adapter.in.web.dto.request.CreateWalletRequest;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ApiResponse;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ErrorResponse;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.WalletResponse;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletCommand;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletUseCase;
import sa.uet.digitalwallet_system.application.port.in.GetWalletUseCase;
import sa.uet.digitalwallet_system.application.port.in.ListWalletsUseCase;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.util.List;

@RestController
@RequestMapping("/api/v1/wallets")
@RequiredArgsConstructor
@Tag(
        name = "Wallet",
        description = "Endpoints for managing digital wallet"
)
@SecurityRequirement(name = "bearerAuth")
public class WalletController {

    private final GetWalletUseCase getWalletUseCase;
    private final ListWalletsUseCase listWalletsUseCase;
    private final CreateWalletUseCase createWalletUseCase;

    @GetMapping
    @Operation(summary = "List current user's wallets")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "Wallets retrieved, default wallet first"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "401",
                    description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            )
    })
    public ResponseEntity<ApiResponse<List<WalletResponse>>> listWallets(
            @AuthenticationPrincipal Long userId) {

        List<WalletResponse> wallets = listWalletsUseCase
                .listWallets(userId)
                .stream()
                .map(WalletResponse::fromDomain)
                .toList();

        return ResponseEntity.ok(ApiResponse.success(wallets));
    }

    @PostMapping
    @Operation(summary = "Create a wallet in VND or USD")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "201",
                    description = "Wallet created"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "400",
                    description = "Missing or unsupported currency",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "401",
                    description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "409",
                    description = "Wallet in this currency already exists",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            )
    })
    public ResponseEntity<ApiResponse<WalletResponse>> createWallet(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody CreateWalletRequest request) {

        Wallet wallet = createWalletUseCase.createWallet(
                new CreateWalletCommand(
                        userId, request.getCurrency()
                )
        );

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(
                        "Wallet created successfully",
                        WalletResponse.fromDomain(wallet)
                ));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a wallet owned by the current user")
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "Wallet retrieved"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "400",
                    description = "Wallet ID is not a number",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "401",
                    description = "Not authenticated",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "Wallet not found or not owned by the current user",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))
            )
    })
    public ResponseEntity<ApiResponse<WalletResponse>> getWallet(
            @AuthenticationPrincipal Long userId,
            @PathVariable("id") Long walletId) {

        Wallet wallet = getWalletUseCase.getWallet(
                userId, walletId
        );

        return ResponseEntity.ok(
                ApiResponse.success(
                        WalletResponse.fromDomain(wallet)
                )
        );
    }

    @GetMapping("/me")
    @Operation(
            summary = "Get current user's wallet",
            description = "Retrieves the default VND wallet"
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "Wallet retrieved successfully"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "401",
                    description = "Not authenticated",
                    content = @Content(
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "Wallet not found",
                    content = @Content(
                            schema = @Schema(
                                    implementation = ErrorResponse.class
                            )
                    )
            )
    })
    public ResponseEntity<ApiResponse<WalletResponse>> getMyWallet(
            @AuthenticationPrincipal Long userId) {

        Wallet wallet = getWalletUseCase.getWallet(userId);

        return ResponseEntity.ok(
                ApiResponse.success(
                        WalletResponse.fromDomain(wallet)
                )
        );
    }
}
