package sa.uet.digitalwallet_system.adapter.in.web.handler;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import sa.uet.digitalwallet_system.adapter.in.web.dto.response.ErrorResponse;
import sa.uet.digitalwallet_system.domain.exception.WalletNumberCollisionException;

import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/test");

    @Test
    void unexpectedErrorDoesNotLeakInternalMessage() {
        var res = handler.handleGenericException(
                new RuntimeException("SQL: select * from users where password_hash=..."), request);
        assertEquals(500, res.getStatusCode().value());
        ErrorResponse body = res.getBody();
        assertNotNull(body);
        assertEquals("Internal server error", body.getMessage());
        assertEquals("/api/v1/test", body.getPath());
    }

    @Test
    void unknownRouteReturns404NotServerError() {
        var res = handler.handleGenericException(
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/nope", "api/v1/nope"), request);
        assertEquals(404, res.getStatusCode().value());
    }

    @Test
    void unsupportedMethodReturns405NotServerError() {
        var res = handler.handleGenericException(
                new HttpRequestMethodNotSupportedException("PATCH"), request);
        assertEquals(405, res.getStatusCode().value());
    }

    @Test
    void constraintViolationReturns409WithoutDetails() {
        var res = handler.handleDataIntegrityViolation(
                new DataIntegrityViolationException("Duplicate entry 'bob' for key 'uq_users_username'"), request);
        assertEquals(409, res.getStatusCode().value());
        assertFalse(res.getBody().getMessage().contains("uq_users_username"));
    }

    @Test
    void lockConflictReturns409WithRetryAfter() {
        var res = handler.handlePessimisticLockingFailure(
                new CannotAcquireLockException("Lock wait timeout exceeded"), request);
        assertEquals(409, res.getStatusCode().value());
        assertEquals("1", res.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void walletNumberCollisionReturns409() {
        var res = handler.handleWalletNumberCollision(
                new WalletNumberCollisionException("123", null), request);
        assertEquals(409, res.getStatusCode().value());
    }
}
