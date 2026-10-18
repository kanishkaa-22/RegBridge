package com.regbridge.core.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Per-IP limit on login attempts (successful or not): at most N in any rolling minute. Besides the per-account
 * lockout, this slows down guessing across many accounts from one address. In memory, per app instance (like the
 * sessions). The client address is the TCP peer (request.getRemoteAddr()). Forwarded headers (X-Forwarded-For,
 * Forwarded) are never trusted: server.forward-headers-strategy is pinned to none, so neither Tomcat nor Spring
 * rewrites the address from them (Spring Boot would otherwise switch it on by itself on a detected cloud platform).
 * Behind a reverse proxy, every client would share the proxy's address: configure that proxy as trusted first.
 */
@Component
public class LoginRateLimiter {

	static final Duration WINDOW = Duration.ofMinutes(1);

	/** Above this many tracked addresses, idle ones are dropped so the map can't grow without bound. */
	private static final int PRUNE_ABOVE = 10_000;

	private final int perMinute;
	private final Clock clock;
	private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

	public LoginRateLimiter(@Value("${regbridge.security.login-attempts-per-minute:10}") int perMinute, Clock clock) {
		if (perMinute < 1) {
			throw new IllegalArgumentException("regbridge.security.login-attempts-per-minute must be at least 1");
		}
		this.perMinute = perMinute;
		this.clock = clock;
	}

	/**
	 * Records an attempt from this address. Returns 0 if it is allowed, otherwise the seconds until the next one
	 * would be (for Retry-After); a refused attempt is not recorded.
	 */
	public long tryAcquire(String address) {
		Instant now = clock.instant();
		if (attempts.size() > PRUNE_ABOVE) {
			prune(now);
		}
		Deque<Instant> times = attempts.computeIfAbsent(address, key -> new ArrayDeque<>());
		synchronized (times) {
			dropOlderThanWindow(times, now);
			if (times.size() >= perMinute) {
				Duration wait = Duration.between(now, times.peekFirst().plus(WINDOW));
				return Math.max(1, (wait.toMillis() + 999) / 1000);
			}
			times.addLast(now);
			return 0;
		}
	}

	private void prune(Instant now) {
		attempts.entrySet().removeIf(entry -> {
			synchronized (entry.getValue()) {
				dropOlderThanWindow(entry.getValue(), now);
				return entry.getValue().isEmpty();
			}
		});
	}

	private static void dropOlderThanWindow(Deque<Instant> times, Instant now) {
		Instant cutoff = now.minus(WINDOW);
		while (!times.isEmpty() && !times.peekFirst().isAfter(cutoff)) {
			times.removeFirst();
		}
	}
}
