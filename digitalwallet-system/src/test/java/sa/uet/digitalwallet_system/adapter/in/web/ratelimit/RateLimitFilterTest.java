package sa.uet.digitalwallet_system.adapter.in.web.ratelimit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import sa.uet.digitalwallet_system.application.port.out.RateLimitPort;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RateLimitFilterTest {

    /** In-memory stand-in for the shared Redis counter. */
    static class CountingPort implements RateLimitPort {
        final Map<String, Integer> counts = new HashMap<>();
        @Override
        public boolean tryAcquire(String key, int limit, Duration window) {
            return counts.merge(key, 1, Integer::sum) <= limit;
        }
    }

    private final CountingPort port = new CountingPort();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedUserOverLimitGets429WithRetryAfterAndRequestStops() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(port, 3, 0, false);
        login(42L);
        for (int i = 0; i < 3; i++) {
            assertEquals(200, call(filter, "/api/v1/wallets").getStatus());
        }
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/wallets"), res, chain);

        assertEquals(429, res.getStatus());
        assertEquals("1", res.getHeader("Retry-After"));
        assertNull(chain.getRequest(), "rejected request must not reach the controller");
        assertTrue(res.getContentAsString().contains("\"status\":429"));
    }

    @Test
    void usersHaveSeparateBudgets() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(port, 1, 0, false);
        login(1L);
        assertEquals(200, call(filter, "/api/v1/wallets").getStatus());
        login(2L);
        assertEquals(200, call(filter, "/api/v1/wallets").getStatus());
        assertEquals(List.of("user:1", "user:2"), port.counts.keySet().stream().sorted().toList());
    }

    @Test
    void loginIsLimitedPerClientIpUsingProxyHeaderOnlyWhenTrusted() throws Exception {
        RateLimitFilter trusted = new RateLimitFilter(port, 0, 1, true);
        MockHttpServletRequest a = post("/api/v1/auth/login", "10.0.0.1");
        MockHttpServletRequest b = post("/api/v1/auth/login", "10.0.0.2");
        assertEquals(200, run(trusted, a).getStatus());
        assertEquals(200, run(trusted, b).getStatus(), "different client behind the same proxy");
        assertEquals(429, run(trusted, post("/api/v1/auth/login", "10.0.0.1")).getStatus());
        assertEquals("60", run(trusted, post("/api/v1/auth/login", "10.0.0.1")).getHeader("Retry-After"));

        CountingPort other = new CountingPort();
        RateLimitFilter untrusted = new RateLimitFilter(other, 0, 5, false);
        run(untrusted, post("/api/v1/auth/register", "spoofed"));
        assertTrue(other.counts.containsKey("auth:127.0.0.1"), "header ignored when not behind a trusted proxy");
    }

    @Test
    void zeroLimitsDisableThrottlingAndAnonymousCallsAreNotCountedPerUser() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(port, 0, 0, false);
        login(7L);
        for (int i = 0; i < 50; i++) {
            assertEquals(200, call(filter, "/api/v1/wallets").getStatus());
        }
        SecurityContextHolder.clearContext();
        RateLimitFilter userOnly = new RateLimitFilter(port, 1, 0, false);
        assertEquals(200, call(userOnly, "/api/v1/wallets").getStatus());
        assertEquals(200, call(userOnly, "/api/v1/wallets").getStatus());
        assertTrue(port.counts.isEmpty());
    }

    private static void login(long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId, null, List.of()));
    }

    private static MockHttpServletRequest post(String path, String realIp) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
        req.addHeader("X-Real-IP", realIp);
        return req;
    }

    private static MockHttpServletResponse call(RateLimitFilter filter, String path) throws Exception {
        return run(filter, new MockHttpServletRequest("GET", path));
    }

    private static MockHttpServletResponse run(RateLimitFilter filter, MockHttpServletRequest req) throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }
}
