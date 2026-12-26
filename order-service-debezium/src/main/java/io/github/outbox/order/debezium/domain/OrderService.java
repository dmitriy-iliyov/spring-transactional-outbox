package io.github.outbox.order.debezium.domain;

import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderCreatedEvent;
import io.github.outbox.contract.OrderEventTypes;
import io.github.outbox.contract.OrderLine;
import io.github.outbox.order.debezium.api.OrderApi;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository repository;
    private final OutboxWriter outbox;
    private final Clock clock;

    public OrderService(OrderRepository repository, OutboxWriter outbox, Clock clock) {
        this.repository = repository; this.outbox = outbox; this.clock = clock;
    }

    @Transactional
    public OrderApi.Response create(OrderApi.CreateRequest request, String correlationId) {
        Instant createdAt = now();
        OrderApi.Response order = repository.create(request.customerId(), request.items(), createdAt);
        OrderCreatedEvent event = new OrderCreatedEvent(order.id(), order.customerId(), request.items().stream()
                .map(item -> new OrderLine(item.productId(), item.quantity(), item.price().setScale(2))).toList(),
                order.total(), createdAt, correlationId(correlationId), null);
        outbox.write(OrderEventTypes.ORDER_CREATED, order.id(), event);
        return order;
    }

    @Transactional(readOnly = true)
    public OrderApi.Response get(long id) { return repository.find(id).orElseThrow(() -> new OrderNotFoundException(id)); }

    @Transactional
    public OrderApi.Response cancel(long id, String correlationId) {
        OrderApi.Response order = repository.cancel(id, now()).orElseThrow(() -> repository.exists(id)
                ? new OrderAlreadyCancelledException(id) : new OrderNotFoundException(id));
        outbox.write(OrderEventTypes.ORDER_CANCELLED, id,
                new OrderCancelledEvent(id, order.customerId(), order.cancelledAt(), correlationId(correlationId), null));
        return order;
    }

    private java.time.Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private static String correlationId(String value) { return value == null || value.isBlank() ? UUID.randomUUID().toString() : value; }
}
