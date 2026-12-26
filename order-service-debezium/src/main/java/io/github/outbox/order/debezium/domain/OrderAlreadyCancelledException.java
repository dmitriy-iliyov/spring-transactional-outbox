package io.github.outbox.order.debezium.domain;

public class OrderAlreadyCancelledException extends RuntimeException {
    public OrderAlreadyCancelledException(long id) { super("Order %d is already cancelled".formatted(id)); }
}
