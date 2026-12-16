package sa.uet.digitalwallet_system.adapter.in.web.ratelimit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import sa.uet.digitalwallet_system.application.port.out.RateLimitPort;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Throttling at the edge, right after JWT authentication and before any controller or DB work.
 * <ul>
 *   <li>Authenticated calls: at most {@code userPerSecond} requests per user per second.</li>
 *   <li>Login / register: at most {@code authPerMinute} requests per client IP per minute
 *       (slows down password guessing and mass sign-ups).</li>
 * </ul>
 * A limit of 0 disables that rule. Over the limit the caller gets {@code 429} with
 * {@code Retry-After}; the request never reaches the database.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final RateLimitPort rateLimitPort;
    private final int userPerSecond;
    private final int authPerMinute;
    private final boolean trustProxyHeaders;

    public RateLimitFilter(RateLimitPort rateLimitPort, int userPerSecond, int authPerMinute,
                           boolean trustProxyHeaders) {
        this.rateLimitPort = rateLimitPort;
        this.userPerSecond = userPerSecond;
        this.authPerMinute = authPerMinute;
        this.trustProxyHeaders = trustProxyHeaders;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();

        if (authPerMinute > 0 && isAuthEndpoint(path)) {
            if (!rateLimitPort.tryAcquire("auth:" + clientIp(request), authPerMinute, MINUTE)) {
                reject(response, path, authPerMinute, "minute", 60);
                return;
            }
        } else if (userPerSecond > 0) {
            Long userId = currentUserId();
            if (userId != null && !rateLimitPort.tryAcquire("user:" + userId, userPerSecond, SECOND)) {
                reject(response, path, userPerSecond, "second", 1);
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean isAuthEndpoint(String path) {
        return path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/register");
    }

    private static Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Long id ? id : null;
    }

    /** Behind nginx every request comes from the proxy, so use the X-Real-IP it sets. */
    private String clientIp(HttpServletRequest request) {
        if (trustProxyHeaders) {
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                return realIp.trim();
            }
        }
        return request.getRemoteAddr();
    }

    private static void reject(HttpServletResponse response, String path, int limit, String per,
                               int retryAfterSeconds) throws IOException {
        response.setStatus(429);
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setHeader("X-RateLimit-Limit", limit + "/" + per);
        response.setContentType("application/json");
        response.getWriter().write("{\"timestamp\":\"" + LocalDateTime.now(ZoneOffset.UTC)
                + "\",\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Rate limit exceeded: "
                + limit + " requests per " + per + "\",\"path\":\"" + path.replace("\"", "") + "\"}");
    }
}
