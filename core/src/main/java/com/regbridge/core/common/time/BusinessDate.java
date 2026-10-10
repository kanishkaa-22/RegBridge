package com.regbridge.core.common.time;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.stereotype.Component;

/**
 * "Today" as the business sees it: the date in India, whatever the server's time zone.
 * (In UTC it is still yesterday between 00:00 and 05:30 IST.)
 */
@Component
public class BusinessDate {

	public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

	private final Clock clock;

	public BusinessDate(Clock clock) {
		this.clock = clock;
	}

	public LocalDate today() {
		return LocalDate.ofInstant(clock.instant(), ZONE);
	}
}
