package com.regbridge.core.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.context.annotation.Import;

/**
 * Marks a database test: it runs against the shared throwaway PostgreSQL 18 container
 * (migrated by Flyway, seeded once), never against regbridge_dev.
 * Fails with a clear message if Docker isn't running.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ExtendWith(DockerRequiredExtension.class)
@Import(TestcontainersConfiguration.class)
public @interface WithPostgres {
}
