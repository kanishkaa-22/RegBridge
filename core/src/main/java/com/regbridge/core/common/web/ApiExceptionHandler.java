package com.regbridge.core.common.web;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * Turns every error into Problem Details (RFC 9457, application/problem+json).
 * Extends ResponseEntityExceptionHandler so Spring's own errors (bad JSON, bad path value, ...)
 * use the same format.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	/** Our own business errors: 400 / 401 / 403 / 404 / 409 / 429 with stable types (and headers such as Retry-After). */
	@ExceptionHandler(ApiProblemException.class)
	ResponseEntity<ProblemDetail> handleApiProblem(ApiProblemException ex) {
		ResponseEntity.BodyBuilder response = ResponseEntity.status(ex.getStatus());
		ex.getHeaders().forEach(response::header);
		return response.body(ex.toProblemDetail());
	}

	/** Another transaction holds the row lock longer than the lock timeout. */
	@ExceptionHandler(PessimisticLockingFailureException.class)
	ResponseEntity<ProblemDetail> handleLockTimeout(PessimisticLockingFailureException ex) {
		ProblemDetail problem = problem(HttpStatus.CONFLICT, "resource-busy", "Resource busy",
				"Another request is changing this resource right now. Try again in a moment.");
		return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
	}

	/**
	 * A database rule (CHECK, trigger) refused a change. The service checks every rule first,
	 * so reaching this means a bug: log it, and don't leak SQL to the client.
	 */
	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<ProblemDetail> handleDatabaseRule(DataAccessException ex) {
		log.error("Database refused a change that the service allowed", ex);
		ProblemDetail problem = problem(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal error",
				"The change was refused by a database rule. This is a bug and has been logged.");
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem);
	}

	/** Wrong type in a path variable, query parameter or header, e.g. id = "abc" or status = "maybe". */
	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		String detail = ex instanceof MethodArgumentTypeMismatchException mismatch
				? describe(mismatch)
				: "A value has the wrong type.";
		return handleExceptionInternal(ex, invalidInput(detail), headers, status, request);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return handleExceptionInternal(ex, invalidInput(describe(ex)), headers, status, request);
	}

	/** A multipart upload above spring.servlet.multipart.max-file-size: 413, like the service's own size check. */
	@Override
	protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail problem = problem(HttpStatus.CONTENT_TOO_LARGE, "document-too-large", "Document too large",
				"The upload is larger than the maximum allowed size.");
		return handleExceptionInternal(ex, problem, headers, HttpStatus.CONTENT_TOO_LARGE, request);
	}

	/** A required multipart part is missing, e.g. the document's "file". */
	@Override
	protected ResponseEntity<Object> handleMissingServletRequestPart(MissingServletRequestPartException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		return handleExceptionInternal(ex, invalidInput("Part '%s' is required.".formatted(ex.getRequestPartName())),
				headers, status, request);
	}

	/** Names the field when a JSON value has the wrong type, e.g. "Field 'artifactId' must be a UUID." */
	private static String describe(HttpMessageNotReadableException ex) {
		if (ex.getMostSpecificCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()
				&& mismatch.getPath().getLast().getPropertyName() != null && mismatch.getTargetType() != null) {
			Class<?> type = mismatch.getTargetType();
			String expected = type == UUID.class ? "a UUID" : type == String.class ? "a string" : "a " + type.getSimpleName();
			return "Field '%s' must be %s.".formatted(mismatch.getPath().getLast().getPropertyName(), expected);
		}
		return "Request body is not valid JSON.";
	}

	private static String describe(MethodArgumentTypeMismatchException ex) {
		MethodParameter parameter = ex.getParameter();
		String kind = parameter.hasParameterAnnotation(PathVariable.class) ? "Path variable"
				: parameter.hasParameterAnnotation(RequestHeader.class) ? "Header"
				: "Parameter";
		Class<?> type = ex.getRequiredType();
		String expected;
		if (type == LocalDate.class) {
			expected = "must be a date (YYYY-MM-DD)";
		}
		else if (type == Instant.class) {
			expected = "must be a timestamp (ISO-8601, e.g. 2026-10-17T06:30:00Z)";
		}
		else if (type != null && type.isEnum()) {
			expected = "must be one of: " + Arrays.stream(type.getEnumConstants())
					.map(Object::toString).collect(Collectors.joining(", "));
		}
		else {
			expected = "must be a " + (type == null ? "valid value" : type.getSimpleName());
		}
		return "%s '%s' %s; got '%s'.".formatted(kind, ex.getName(), expected, ex.getValue());
	}

	private static ProblemDetail invalidInput(String detail) {
		return problem(HttpStatus.BAD_REQUEST, "invalid-input", "Invalid input", detail);
	}

	private static ProblemDetail problem(HttpStatus status, String type, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(URI.create(ApiProblemException.TYPE_PREFIX + type));
		problem.setTitle(title);
		return problem;
	}
}
