package com.regbridge.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class LoginRateLimiterTest {

	/** A clock the test moves forward. */
	static final class StepClock extends Clock {

		private Instant now = Instant.parse("2026-10-17T06:00:00Z");

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}

	private final StepClock clock = new StepClock();
	private final LoginRateLimiter limiter = new LoginRateLimiter(10, clock);

	@Test
	void tenAttemptsInAMinuteAreAllowedTheEleventhIsRefusedWithTheWait() {
		for (int i = 0; i < 10; i++) {
			assertThat(limiter.tryAcquire("10.0.0.1")).as("attempt " + (i + 1)).isZero();
			clock.advance(Duration.ofSeconds(1));
		}
		// the first attempt was 10 s ago: it leaves the window in 50 s
		assertThat(limiter.tryAcquire("10.0.0.1")).isEqualTo(50);
	}

	@Test
	void theWindowRollsAndRefusedAttemptsDontCount() {
		for (int i = 0; i < 10; i++) {
			limiter.tryAcquire("10.0.0.1");
		}
		clock.advance(Duration.ofSeconds(30));
		for (int i = 0; i < 5; i++) {
			assertThat(limiter.tryAcquire("10.0.0.1")).isPositive();
		}
		clock.advance(Duration.ofSeconds(30));   // a minute after the first ten: they no longer count
		assertThat(limiter.tryAcquire("10.0.0.1")).isZero();
	}

	@Test
	void eachAddressHasItsOwnLimit() {
		for (int i = 0; i < 10; i++) {
			limiter.tryAcquire("10.0.0.1");
		}
		assertThat(limiter.tryAcquire("10.0.0.1")).isPositive();
		assertThat(limiter.tryAcquire("10.0.0.2")).isZero();
	}

	@Test
	void theWaitIsRoundedUpToWholeSeconds() {
		LoginRateLimiter one = new LoginRateLimiter(1, clock);
		one.tryAcquire("a");
		clock.advance(Duration.ofMillis(59_900));
		assertThat(one.tryAcquire("a")).isEqualTo(1);
	}

	@Test
	void aLimitBelowOneIsAConfigurationError() {
		assertThatThrownBy(() -> new LoginRateLimiter(0, clock)).isInstanceOf(IllegalArgumentException.class);
	}
}
