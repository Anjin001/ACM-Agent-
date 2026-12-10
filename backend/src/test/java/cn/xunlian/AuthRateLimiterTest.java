package cn.xunlian;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static cn.xunlian.Models.Account;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthRateLimiterTest {
    private static final String IP = "127.0.0.1";
    private static final Instant START = Instant.parse("2026-12-10T01:00:00Z");
    private static final Account ACCOUNT = new Account(1L, "learner", "unused", false);

    @Test
    void usesASlidingWindowAndKeepsClientKeysSeparate() {
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(START.toEpochMilli());
        AuthRateLimiter limiter = new AuthRateLimiter(clock, 5, 300);
        limiter.authenticate(IP, "learner", () -> null);
        when(clock.millis()).thenReturn(START.plusSeconds(240).toEpochMilli());
        for (int i = 0; i < 4; i++) limiter.authenticate(IP, "learner", () -> null);

        assertThatThrownBy(() -> limiter.authenticate(IP, "LEARNER", () -> ACCOUNT))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode())
                        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(limiter.authenticate("127.0.0.2", "learner", () -> ACCOUNT)).isSameAs(ACCOUNT);
        assertThat(limiter.authenticate(IP, "other", () -> ACCOUNT)).isSameAs(ACCOUNT);

        when(clock.millis()).thenReturn(START.plusSeconds(300).toEpochMilli());
        assertThat(limiter.authenticate(IP, "learner", () -> null)).isNull();
        assertThatThrownBy(() -> limiter.authenticate(IP, "learner", () -> ACCOUNT))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode())
                        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        when(clock.millis()).thenReturn(START.plusSeconds(600).toEpochMilli());
        assertThat(limiter.authenticate(IP, "learner", () -> ACCOUNT)).isSameAs(ACCOUNT);
    }

    @Test
    void successfulLoginClearsPriorFailures() {
        AuthRateLimiter limiter = new AuthRateLimiter(Clock.fixed(START, ZoneOffset.UTC), 5, 300);
        for (int i = 0; i < 4; i++) limiter.authenticate(IP, "learner", () -> null);
        assertThat(limiter.authenticate(IP, "LEARNER", () -> ACCOUNT)).isSameAs(ACCOUNT);
        for (int i = 0; i < 4; i++) assertThat(limiter.authenticate(IP, "learner", () -> null)).isNull();
        assertThat(limiter.authenticate(IP, "learner", () -> ACCOUNT)).isSameAs(ACCOUNT);
    }
}
