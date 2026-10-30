package com.regbridge.core.db;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * A refused start because the schema is behind (SchemaGuard) is reported as Spring Boot's short "APPLICATION FAILED TO
 * START" block: what is wrong and what to do, without the chain of bean-creation errors around it. Registered in
 * META-INF/spring.factories.
 */
public class SchemaBehindFailureAnalyzer extends AbstractFailureAnalyzer<SchemaGuard.SchemaBehindException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, SchemaGuard.SchemaBehindException cause) {
		return new FailureAnalysis(
				"The database's schema doesn't match this version of the app (" + cause.problems() + ").",
				SchemaGuard.SchemaBehindException.ACTION, cause);
	}
}
