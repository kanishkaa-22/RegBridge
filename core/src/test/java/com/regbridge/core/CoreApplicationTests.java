package com.regbridge.core;

import org.junit.jupiter.api.Test;
import com.regbridge.core.testsupport.WithPostgres;
import org.springframework.boot.test.context.SpringBootTest;

/** The whole app starts against the test container: Flyway applies V1 + V2, Hibernate validates. */
@SpringBootTest
@WithPostgres
class CoreApplicationTests {

	@Test
	void contextLoads() {
	}

}
