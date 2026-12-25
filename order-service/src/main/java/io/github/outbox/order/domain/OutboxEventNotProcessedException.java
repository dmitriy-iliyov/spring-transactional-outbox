package io.github.outbox.order.domain;

import java.util.UUID;

public class OutboxEventNotProcessedException extends RuntimeException {

    public OutboxEventNotProcessedException(UUID eventId, String status) {
        super("Outbox event %s cannot be redelivered with status %s".formatted(eventId, status));
    }
}
