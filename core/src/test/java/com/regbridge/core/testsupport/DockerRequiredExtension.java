package com.regbridge.core.testsupport;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;

/**
 * Fails a database test class with one clear sentence when Docker isn't reachable, before
 * Spring tries to start (which would otherwise end in a long Testcontainers stack trace).
 * The check runs once per test run.
 */
public class DockerRequiredExtension implements BeforeAllCallback {

	static final String MESSAGE = "Docker is not running. The database tests start PostgreSQL 18 in Docker "
			+ "(Testcontainers). Start Docker Desktop, wait until it says \"Engine running\", then run the tests "
			+ "again. Unit and web tests don't need Docker and still run.";

	private static Boolean dockerAvailable;

	@Override
	public void beforeAll(ExtensionContext context) {
		if (!isDockerAvailable()) {
			throw new DockerNotRunningException();
		}
	}

	private static synchronized boolean isDockerAvailable() {
		if (dockerAvailable == null) {
			try {
				dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
			}
			catch (RuntimeException ex) {
				dockerAvailable = false;
			}
		}
		return dockerAvailable;
	}

	/** No stack trace: the message says everything. */
	static final class DockerNotRunningException extends IllegalStateException {

		DockerNotRunningException() {
			super(MESSAGE);
		}

		@Override
		public synchronized Throwable fillInStackTrace() {
			return this;
		}
	}
}
