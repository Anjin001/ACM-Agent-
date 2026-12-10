package cn.xunlian;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static cn.xunlian.Models.Account;

@Component
public class AuthRateLimiter {
    private final ConcurrentHashMap<String, ArrayDeque<Long>> failures = new ConcurrentHashMap<>();
    private final AtomicLong nextSweep = new AtomicLong(Long.MIN_VALUE);
    private final Clock clock;
    private final int maxFailedAttempts;
    private final long windowMillis;

    public AuthRateLimiter(Clock clock, @Value("${xunlian.auth.max-failed-attempts:5}") int maxFailedAttempts,
                           @Value("${xunlian.auth.lockout-seconds:300}") long lockoutSeconds) {
        if (maxFailedAttempts < 1 || lockoutSeconds < 1) throw new IllegalArgumentException("Login limits must be positive");
        this.clock = clock;
        this.maxFailedAttempts = maxFailedAttempts;
        this.windowMillis = Math.multiplyExact(lockoutSeconds, 1000);
    }

    Account authenticate(String clientIp, String username, Supplier<Account> attempt) {
        String key = clientIp + "|" + username.toLowerCase(Locale.ROOT);
        sweep(clock.millis());
        // Keep verification and failure recording serialized for this key.
        AtomicReference<Account> authenticated = new AtomicReference<>();
        failures.compute(key, (ignored, recent) -> {
            long now = clock.millis();
            if (recent == null) recent = new ArrayDeque<>();
            removeExpired(recent, now);
            if (recent.size() >= maxFailedAttempts) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "登录尝试过于频繁，请稍后再试");
            }
            Account account = attempt.get();
            if (account != null) {
                authenticated.set(account);
                return null;
            }
            recent.addLast(clock.millis());
            return recent;
        });
        return authenticated.get();
    }

    private void sweep(long now) {
        long due = nextSweep.get();
        if (now < due || !nextSweep.compareAndSet(due, now + windowMillis)) return;
        for (String key : failures.keySet()) {
            failures.computeIfPresent(key, (ignored, recent) -> {
                removeExpired(recent, now);
                return recent.isEmpty() ? null : recent;
            });
        }
    }

    private void removeExpired(ArrayDeque<Long> recent, long now) {
        while (!recent.isEmpty() && recent.peekFirst() <= now - windowMillis) recent.removeFirst();
    }
}
