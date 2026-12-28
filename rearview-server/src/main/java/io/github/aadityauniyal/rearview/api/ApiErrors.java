package io.github.aadityauniyal.rearview.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Errors as {@code {"error": "..."}}, with a message written for the client and nothing from inside the server. */
@RestControllerAdvice
public class ApiErrors {

    /** The body of every error the API answers with. */
    public record Error(String error) {
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Error> notFound(NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new Error(e.getMessage()));
    }
}
