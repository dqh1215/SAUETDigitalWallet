package sa.uet.digitalwallet_system.adapter.in.web.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ErrorResponse;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        final String securitySchemeName = "bearerAuth";
        return new OpenAPI()
                .info(new Info()
                        .title("Digital Wallet API")
                        .version("2.0.0")
                        .description("RESTful API specification for Phase 2 of Digital Wallet system (SA UET): multi-wallet, idempotent and race-safe transactions, paginated history")
                        .contact(new Contact().name("SA UET Digital Wallet Team")))
                .addSecurityItem(new SecurityRequirement().addList(securitySchemeName))
                .components(new Components()
                        .addSecuritySchemes(securitySchemeName,
                                new SecurityScheme()
                                        .name(securitySchemeName)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")));
    }

    /**
     * Adds a default "500 Internal Server Error" response to every operation,
     * referencing the ErrorResponse schema. This ensures all endpoints document
     * the possibility of an unexpected server error without manual annotation.
     */
    @Bean
    public OpenApiCustomizer globalErrorResponseCustomizer() {
        return openApi -> openApi.getPaths().values().forEach(pathItem ->
                pathItem.readOperations().forEach(operation -> {
                    if (!operation.getResponses().containsKey("500")) {
                        operation.getResponses().addApiResponse("500",
                                new ApiResponse()
                                        .description("Internal Server Error")
                                        .content(new Content().addMediaType("application/json",
                                                new MediaType().schema(new Schema<ErrorResponse>()
                                                        .$ref("#/components/schemas/ErrorResponse")))));
                    }
                }));
    }
}
