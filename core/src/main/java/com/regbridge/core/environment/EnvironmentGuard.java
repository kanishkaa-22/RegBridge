package com.regbridge.core.environment;

import com.regbridge.core.imports.DataKind;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * The app refuses to start when the database holds another kind of data than this instance expects
 * (regbridge.environment.expected-data-kind, default synthetic). A database without regbridge.data_kind counts as
 * synthetic, so a real database nobody marked would otherwise run quietly as SYNTHETIC; and a real instance pointed
 * at regbridge_dev by mistake would show REAL on synthetic data. Both stop here, before anyone logs in.
 */
@Component
public class EnvironmentGuard implements ApplicationRunner {

	private final DataKind dataKind;
	private final EnvironmentKind expected;

	public EnvironmentGuard(DataKind dataKind,
			@Value("${regbridge.environment.expected-data-kind:synthetic}") EnvironmentKind expected) {
		this.dataKind = dataKind;
		this.expected = expected;
	}

	@Override
	public void run(ApplicationArguments args) {
		check(dataKind.real() ? EnvironmentKind.real : EnvironmentKind.synthetic, expected);
	}

	static void check(EnvironmentKind database, EnvironmentKind expected) {
		if (database != expected) {
			throw new IllegalStateException("This instance expects " + expected + " data (regbridge.environment."
					+ "expected-data-kind), but the database holds " + database + " data (its regbridge.data_kind"
					+ " setting; not set = synthetic). Point DB_URL at the right database, or mark the real database"
					+ " once as its owner: ALTER DATABASE regbridge SET regbridge.data_kind = 'real'.");
		}
	}
}
