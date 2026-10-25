package com.regbridge.core.environment;

import java.time.ZoneId;

import com.regbridge.core.imports.DataKind;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * The app refuses to start when the database holds another kind of data than this instance expects
 * (regbridge.environment.expected-data-kind, default synthetic). A database without regbridge.data_kind counts as
 * synthetic, so a real database nobody marked would otherwise run quietly as SYNTHETIC; and a real instance pointed
 * at regbridge_dev by mistake would show REAL on synthetic data. Both stop here: after every bean is ready but
 * before the web server takes a single request.
 * <p>
 * The real instance also runs only in UTC (-Duser.timezone=UTC): the app computes India's business date explicitly
 * (BusinessDate), and the Windows default zone name Asia/Calcutta is refused by PostgreSQL on Debian 13.
 */
@Component
public class EnvironmentGuard implements SmartInitializingSingleton {

	private final DataKind dataKind;
	private final EnvironmentKind expected;

	public EnvironmentGuard(DataKind dataKind,
			@Value("${regbridge.environment.expected-data-kind:synthetic}") EnvironmentKind expected) {
		this.dataKind = dataKind;
		this.expected = expected;
	}

	@Override
	public void afterSingletonsInstantiated() {
		check(dataKind.real() ? EnvironmentKind.real : EnvironmentKind.synthetic, expected);
		checkZone(expected, ZoneId.systemDefault());
	}

	static void check(EnvironmentKind database, EnvironmentKind expected) {
		if (database != expected) {
			throw new IllegalStateException("This instance expects " + expected + " data (regbridge.environment."
					+ "expected-data-kind), but the database holds " + database + " data (its regbridge.data_kind"
					+ " setting; not set = synthetic). Point DB_URL at the right database, or mark the real database"
					+ " once as its owner: ALTER DATABASE regbridge SET regbridge.data_kind = 'real'.");
		}
	}

	static void checkZone(EnvironmentKind expected, ZoneId zone) {
		if (expected == EnvironmentKind.real && !zone.normalized().equals(ZoneId.of("UTC").normalized())) {
			throw new IllegalStateException("The real instance runs in UTC, but the JVM's time zone is " + zone
					+ ". Start it with -Duser.timezone=UTC (docs/real-data/run-instance.ps1 does).");
		}
	}
}
