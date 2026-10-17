package com.regbridge.core.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.regbridge.core.security.ApiKeyAuthenticator;
import com.regbridge.core.security.SecurityConfig;
import com.regbridge.core.security.SecurityProblems;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * For @WebMvcTest: the app's real security filter chain (SecurityConfig), not Spring Boot's default one. The API
 * key check needs the database, so it is a mock that accepts no key.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(WithWebSecurity.Beans.class)
public @interface WithWebSecurity {

	@TestConfiguration(proxyBeanMethods = false)
	@Import({ SecurityConfig.class, SecurityProblems.class })
	class Beans {

		@Bean
		ApiKeyAuthenticator apiKeyAuthenticator() {
			return Mockito.mock(ApiKeyAuthenticator.class);
		}
	}
}
