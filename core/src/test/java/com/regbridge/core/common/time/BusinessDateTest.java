package com.regbridge.core.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

/**
 * The business date is India's, whatever zone the JVM runs in (the real instance runs in UTC): a new day starts at
 * 18:30 UTC.
 */
class BusinessDateTest {

	private static LocalDate todayAt(String instant, String jvmZone) {
		return new BusinessDate(Clock.fixed(Instant.parse(instant), ZoneId.of(jvmZone))).today();
	}

	@Test
	void midnightInIndiaIsHalfPastSixInTheEveningUtc() {
		assertThat(todayAt("2026-10-24T18:29:59Z", "UTC")).isEqualTo(LocalDate.of(2026, 10, 24));
		assertThat(todayAt("2026-10-24T18:30:00Z", "UTC")).isEqualTo(LocalDate.of(2026, 10, 25));
	}

	@Test
	void theJvmZoneDoesNotMatter() {
		for (String zone : new String[] { "UTC", "Asia/Kolkata", "America/New_York" }) {
			assertThat(todayAt("2026-10-24T20:00:00Z", zone)).as(zone).isEqualTo(LocalDate.of(2026, 10, 25));
		}
	}
}
