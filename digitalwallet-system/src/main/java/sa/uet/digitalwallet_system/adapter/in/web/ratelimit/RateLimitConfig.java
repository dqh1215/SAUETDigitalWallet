package sa.uet.digitalwallet_system.adapter.in.web.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import sa.uet.digitalwallet_system.adapter.out.redis.RedisCircuit;
import sa.uet.digitalwallet_system.adapter.out.redis.RedisRateLimitAdapter;
import sa.uet.digitalwallet_system.application.port.out.RateLimitPort;

/** Wires throttling only when {@code app.ratelimit.enabled=true}; SecurityConfig adds the filter. */
@Configuration
@ConditionalOnProperty(name = "app.ratelimit.enabled", havingValue = "true")
public class RateLimitConfig {

    @Bean
    RateLimitPort rateLimitPort(StringRedisTemplate redis, RedisCircuit circuit) {
        return new RedisRateLimitAdapter(redis, circuit);
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimitPort port,
                                    @Value("${app.ratelimit.user-per-second:20}") int userPerSecond,
                                    @Value("${app.ratelimit.auth-per-minute:60}") int authPerMinute,
                                    @Value("${app.ratelimit.trust-proxy-headers:false}") boolean trustProxy) {
        return new RateLimitFilter(port, userPerSecond, authPerMinute, trustProxy);
    }

    /** Only run inside the security chain (after JWT), not a second time as a plain servlet filter. */
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
