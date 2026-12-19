package io.github.outbox.order.e2e;

import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderEventTypes;
import io.github.outbox.order.e2e.OrderApi.Response;
import io.github.outbox.order.e2e.OrderEventsProbe.PublishedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxDlqApiEndToEndTest extends OrderServiceEndToEndTestBase {

    private final OutboxDlqTable dlq = new OutboxDlqTable();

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
    @DisplayName("E2E PATCH /outbox-dlq/events/{id} when set to TO_RETRY should republish the event once and remove it from the DLQ")
    void retry_whenDlqEventIsSetToRetry_shouldRepublishOnceAndRemoveFromDlq() {
        // given
        UUID eventId = UUID.randomUUID();
        long orderId = newCustomerId();
        long customerId = newCustomerId();
        String payload = """
                {"orderId":%d,"customerId":%d,"occurredAt":"2026-11-27T09:42:10.654321Z","correlationId":"%s","traceParent":null}
                """.formatted(orderId, customerId, UUID.randomUUID()).trim();
        dlq.insertMovedEvent(
                eventId,
                OrderEventTypes.ORDER_CANCELLED,
                OrderCancelledEvent.class.getName(),
                payload
        );

        // when
        Response patched = api.dlqUpdateStatus(eventId, "TO_RETRY");

        // then
        assertThat(patched.status()).as(patched.body()).isEqualTo(204);
        Waits.awaitDelivery()
                .until(() -> events.events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId).size() == 1);
        PublishedEvent published = events.events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId).getFirst();
        assertThat(published.headers().get("oncebox_event_id")).isEqualTo(eventId.toString());
        Waits.awaitDelivery().until(() -> !dlq.exists(eventId));
        Waits.awaitQuiet()
                .until(() -> events.events(OrderEventTypes.ORDER_CANCELLED, "orderId", orderId).size() == 1);
    }
}
