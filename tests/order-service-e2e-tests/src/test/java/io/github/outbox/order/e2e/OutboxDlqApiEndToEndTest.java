
package io.github.outbox.order.e2e;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderCreatedEvent;
import io.github.outbox.contract.OrderEventTypes;
import io.github.outbox.order.e2e.OrderApi.Response;
import io.github.outbox.order.e2e.OrderEventsProbe.PublishedEvent;

class OutboxDlqApiEndToEndTest extends OrderServiceEndToEndTestBase {

    private final OutboxDlqTable dlqTable = new OutboxDlqTable();

    OutboxDlqApiEndToEndTest(@LocalServerPort int port) {
        super(port);
    }

    @Test
    @DisplayName("E2E GET /outbox-dlq/events/count when the service runs should answer the number of DLQ events")
    void count_whenServiceRuns_shouldAnswerTheNumberOfDlqEvents() {
        // when
        Response count = api.dlqCount();

        // then
        assertThat(count.status()).as(count.body()).isEqualTo(200);
        assertThat(count.json().isNumber()).as(count.body()).isTrue();
    }

    @Test
    @DisplayName("E2E PATCH /outbox-dlq/events/{id} when status is TO_RETRY should publish the ORDER_CREATED event once")
    void retry_whenEventIsMovedToRetry_shouldPublishItOnce() {
        // given
        UUID eventId = UUID.randomUUID();
        long orderId = newCustomerId();
        long customerId = newCustomerId();

        String payload = """
                {
                    "orderId": %d,
                    "customerId": %d,
                    "lines": [
                        {
                            "productId": "sku-1",
                            "quantity": 2,
                            "price": 10.50
                        }
                    ],
                    "total": 21.00,
                    "occurredAt": "%s",
                    "correlationId": "e2e-dlq-retry",
                    "traceParent": null
                }
                """.formatted(orderId, customerId, Instant.now());

        dlqTable.insert(
                eventId,
                OrderEventTypes.ORDER_CREATED,
                OrderCreatedEvent.class.getName(),
                payload
        );

        // when
        Response retried = api.retryDlqEvent(eventId.toString());

        // then
        assertThat(retried.status()).as(retried.body()).isEqualTo(204);

        Waits.awaitDelivery().until(() ->
                events.events(OrderEventTypes.ORDER_CREATED, "orderId", orderId).size() == 1
        );

        Waits.awaitQuiet().until(() ->
                events.events(OrderEventTypes.ORDER_CREATED, "orderId", orderId).size() == 1
        );

        PublishedEvent published = events
                .events(OrderEventTypes.ORDER_CREATED, "orderId", orderId)
                .getFirst();

        assertThat(published.headers().get("oncebox_event_id"))
                .isEqualTo(eventId.toString());

        assertThat(published.payload().get("orderId").asLong())
                .isEqualTo(orderId);

        assertThat(dlqTable.exists(eventId)).isFalse();
    }

    @Test
    @DisplayName("E2E PATCH /outbox-dlq/events/{id} when set to TO_RETRY should republish the ORDER_CANCELLED event once and remove it from the DLQ")
    void retry_whenDlqEventIsSetToRetry_shouldRepublishOnceAndRemoveFromDlq() {
        // given
        UUID eventId = UUID.randomUUID();
        long orderId = newCustomerId();
        long customerId = newCustomerId();

        String payload = """
                {"orderId":%d,"customerId":%d,"occurredAt":"2026-11-27T09:42:10.654321Z","correlationId":"%s","traceParent":null}
                """.formatted(orderId, customerId, UUID.randomUUID()).trim();

        dlqTable.insertMovedEvent(
                eventId,
                OrderEventTypes.ORDER_CANCELLED,
                OrderCancelledEvent.class.getName(),
                payload
        );

        // when
        Response patched = api.dlqUpdateStatus(eventId, "TO_RETRY");

        // then
        assertThat(patched.status()).as(patched.body()).isEqualTo(204);

        Waits.awaitDelivery().until(() ->
                events.events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId).size() == 1
        );

        PublishedEvent published = events
                .events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId)
                .getFirst();

        assertThat(published.headers().get("oncebox_event_id"))
                .isEqualTo(eventId.toString());

        assertThat(dlqTable.exists(eventId)).isFalse();

        Waits.awaitQuiet().until(() ->
                events.events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId).size() == 1
        );
    }
}
