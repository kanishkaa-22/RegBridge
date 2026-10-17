package com.regbridge.core.testsupport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;

import com.regbridge.core.user.UserRole;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithSecurityContext;
import org.springframework.security.test.context.support.WithSecurityContextFactory;

/**
 * Default caller for a MockMvc test class (a logged-in user of this role); a request can override it with
 * TestAuth.as(...) or anonymous().
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@WithSecurityContext(factory = WithAuthenticatedUser.Factory.class)
public @interface WithAuthenticatedUser {

	UserRole role() default UserRole.reviewer;

	/** Fixed id of the default caller. */
	String id() default "0d0d0d0d-0000-4000-8000-00000000d0d0";

	final class Factory implements WithSecurityContextFactory<WithAuthenticatedUser> {

		@Override
		public SecurityContext createSecurityContext(WithAuthenticatedUser annotation) {
			SecurityContext context = SecurityContextHolder.createEmptyContext();
			context.setAuthentication(TestAuth.token(TestAuth.principal(UUID.fromString(annotation.id()), annotation.role())));
			return context;
		}
	}
}
