package com.regbridge.core.common.web;

import java.io.IOException;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * Serves the built UI (copied into classpath:/static/) from the same origin as the API, so the session cookie,
 * CSRF and the CSP 'self' need no cross-origin exceptions. Files are served as they are; any other path without a
 * file extension (a client-side route such as /mappings/123) gets index.html. Paths under /api/ never do: an
 * unknown API path stays a 404 Problem Detail. Spring Boot's own static mapping is off
 * (spring.web.resources.add-mappings=false), so this is the only one. In development the Vite dev server serves
 * the UI and proxies /api to the backend, which gives the browser the same single origin.
 */
@Configuration
public class SpaWebConfig implements WebMvcConfigurer {

	static final String LOCATION = "classpath:/static/";

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/**")
				.addResourceLocations(LOCATION)
				.resourceChain(true)
				.addResolver(new SpaFallbackResolver());
	}

	static final class SpaFallbackResolver extends PathResourceResolver {

		@Override
		protected Resource getResource(String resourcePath, Resource location) throws IOException {
			Resource file = super.getResource(resourcePath, location);
			if (file != null) {
				return file;
			}
			if (resourcePath.startsWith("api/") || resourcePath.equals("api") || lastSegmentHasExtension(resourcePath)) {
				return null;
			}
			return super.getResource("index.html", location);
		}

		private static boolean lastSegmentHasExtension(String path) {
			return path.substring(path.lastIndexOf('/') + 1).contains(".");
		}
	}
}
