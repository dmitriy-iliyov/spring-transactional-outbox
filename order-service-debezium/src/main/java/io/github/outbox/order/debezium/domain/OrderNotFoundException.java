package io.github.outbox.order.debezium.domain;

public class OrderNotFoundException extends RuntimeException {
    public OrderNotFoundException(long id) { super("Order %d was not found".formatted(id)); }
}
