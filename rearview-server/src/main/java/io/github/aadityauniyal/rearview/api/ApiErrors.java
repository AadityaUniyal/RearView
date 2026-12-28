package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.admin.FeedKeys;
import io.github.aadityauniyal.rearview.admin.FeedRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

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

    /** A feed id or a city's short name that is already taken. */
    @ExceptionHandler(FeedRegistry.ConflictException.class)
    public ResponseEntity<Error> conflict(FeedRegistry.ConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new Error(e.getMessage()));
    }

    /** A feed key sent to a server that has no master key to seal it with. */
    @ExceptionHandler(FeedKeys.UnavailableException.class)
    public ResponseEntity<Error> noMasterKey(FeedKeys.UnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Error(e.getMessage()));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<Error> badRequest(BadRequestException e) {
        return ResponseEntity.badRequest().body(new Error(e.getMessage()));
    }

    /** A query parameter that is not the type the endpoint takes, such as {@code ?weeks=four}. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Error> wrongType(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest().body(new Error(e.getName() + " is not valid"));
    }

    /** A request body that is not JSON of the expected shape. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Error> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(new Error("the request body is not valid JSON"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Error> notJson(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(new Error("send the request body as application/json"));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Error> wrongMethod(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(new Error(e.getMethod() + " is not allowed here"));
    }

    /** A query parameter the endpoint needs is missing. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Error> missing(MissingServletRequestParameterException e) {
        return ResponseEntity.badRequest().body(new Error(e.getParameterName() + " is needed"));
    }
}
