package io.github.outbox.order.debezium.api;

import io.github.outbox.order.debezium.domain.OrderAlreadyCancelledException;
import io.github.outbox.order.debezium.domain.OrderNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class OrderExceptionHandler {
    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail notFound(OrderNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, "https://spring-transactional-outbox/errors/order-not-found", exception.getMessage());
    }
    @ExceptionHandler(OrderAlreadyCancelledException.class)
    public ProblemDetail conflict(OrderAlreadyCancelledException exception) {
        return problem(HttpStatus.CONFLICT, "https://spring-transactional-outbox/errors/order-already-cancelled", exception.getMessage());
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail invalidRequest(MethodArgumentNotValidException exception) {
        ProblemDetail detail = problem(HttpStatus.BAD_REQUEST, "https://spring-transactional-outbox/errors/validation", "Request validation failed");
        detail.setProperty("errors", exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new ValidationError(error.getField(), error.getDefaultMessage())).toList());
        return detail;
    }
    private static ProblemDetail problem(HttpStatus status, String type, String message) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setType(java.net.URI.create(type));
        return detail;
    }
    public record ValidationError(String field, String message) { }
}
