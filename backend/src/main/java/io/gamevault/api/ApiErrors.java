package io.gamevault.api;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** API errors as {"status": 409, "message": "..."} so the UI can show why a request failed. */
@RestControllerAdvice
class ApiErrors {

	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<Map<String, Object>> handle(ResponseStatusException e) {
		String message = e.getReason() != null ? e.getReason() : e.getStatusCode().toString();
		return ResponseEntity.status(e.getStatusCode()).body(Map.of("status", e.getStatusCode().value(), "message", message));
	}
}
