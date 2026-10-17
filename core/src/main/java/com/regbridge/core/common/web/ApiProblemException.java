package com.regbridge.core.common.web;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Base class for errors the API reports as Problem Details (RFC 9457).
 * Each subclass fixes the HTTP status, a stable type (urn:regbridge:problem:...) and a title;
 * the message becomes "detail", and extra fields become top-level JSON members.
 */
public abstract class ApiProblemException extends RuntimeException {

	public static final String TYPE_PREFIX = "urn:regbridge:problem:";

	private final HttpStatus status;
	private final String type;
	private final String title;
	private final Map<String, Object> properties = new LinkedHashMap<>();
	private final Map<String, String> headers = new LinkedHashMap<>();

	protected ApiProblemException(HttpStatus status, String type, String title, String detail) {
		super(detail);
		this.status = status;
		this.type = type;
		this.title = title;
	}

	/** Adds an extra JSON member, e.g. mappingId or currentStatus. */
	protected final void property(String name, Object value) {
		properties.put(name, value);
	}

	/** Adds a response header, e.g. Retry-After. */
	protected final void header(String name, String value) {
		headers.put(name, value);
	}

	public Map<String, String> getHeaders() {
		return Map.copyOf(headers);
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getType() {
		return type;
	}

	public ProblemDetail toProblemDetail() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, getMessage());
		problem.setType(URI.create(TYPE_PREFIX + type));
		problem.setTitle(title);
		properties.forEach(problem::setProperty);
		return problem;
	}
}
