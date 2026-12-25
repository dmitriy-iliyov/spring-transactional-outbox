package io.github.outbox.notification.consumer;

import io.github.dmitriyiliyov.oncebox.core.OnceboxHeadersUtils;
import io.github.dmitriyiliyov.oncebox.core.inbox.IdempotentConsumer;
import io.github.dmitriyiliyov.oncebox.starter.inbox.TransactionalConsumer;
import io.github.outbox.contract.OrderEvent;
import io.github.outbox.notification.notification.NotificationService;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTraceContext;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Turns each order event of a batch into exactly one notification, however many times the batch is delivered.
 * <p>
 * The batch form of the inbox check records the ids of the whole batch in the same transaction as the
 * notifications: one round trip to Postgres per batch instead of one per event. A redelivered batch finds its ids
 * and is skipped, and a notification that fails rolls the ids back with it, so the redelivery runs it again.
 * <p>
 * One event failing must not lose the rest of the batch: the batch transaction rolls everything back, so the
 * events are then handled one by one through the record consume, each in its own transaction, and the index of the
 * event that still fails is reported with a {@link BatchListenerFailedException}. The events before it are stored
 * by then, and the error handler retries from it and sends it to the dead letter topic after the retries, as the
 * record mode does. A transient failure still waits with the growing back-off.
 * <p>
 * Handling runs in an {@value OrderEventsListener#HANDLE_SPAN_NAME} span per event, a child of the listener's
 * span, exactly as the record listener does it; the MDC from {@link ConsumerLogContext} is set around each event,
 * not around the whole batch.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "spring.kafka.listener.type", havingValue = "batch")
public class OrderEventsBatchListener {

    @TransactionalConsumer
    private final IdempotentConsumer idempotentConsumer;
    private final NotificationService notificationService;
    private final Tracer tracer;

    @KafkaListener(
            topics = "${app.kafka.order-events-topic}",
            containerFactory = "inboxKafkaListenerContainerFactory"
    )
    public void onOrderEvents(List<Message<OrderEvent>> messages) {
        try {
            idempotentConsumer.consume(
                    messages,
                    OnceboxHeadersUtils::extractId,
                    unconsumed -> unconsumed.forEach(this::handle));
        } catch (Exception e) {
            handleOneByOne(messages, e);
        }
    }

    /**
     * Handles the batch one event at a time, each in its own transaction, and reports the index of the event that
     * still fails, so the error handler commits the offsets of the events before it and retries from it.
     */
    private void handleOneByOne(List<Message<OrderEvent>> messages, Exception batchFailure) {
        log.warn("Batch consume failed, handling {} events one by one: {}", messages.size(),
                batchFailure.toString());
        for (int i = 0; i < messages.size(); i++) {
            Message<OrderEvent> message = messages.get(i);
            try {
                idempotentConsumer.consume(
                        message,
                        OnceboxHeadersUtils::extractId,
                        consumed -> handle(consumed));
            } catch (Exception e) {
                log.warn("Event at index {} of the batch still fails, reporting it: {}", i, e.toString());
                throw new BatchListenerFailedException(
                        "Order event at index %d of the batch failed: %s".formatted(i, e.toString()), e, i);
            }
        }
    }

    private void handle(Message<OrderEvent> message) {
        try (ConsumerLogContext ignored = ConsumerLogContext.of(message)) {
            Span span = handleSpan(message).start();
            try (Tracer.SpanInScope ignoredSpan = tracer.withSpan(span)) {
                notificationService.notify(OnceboxHeadersUtils.extractId(message), message.getPayload());
            } finally {
                span.end();
            }
        }
    }

    private Span.Builder handleSpan(Message<OrderEvent> message) {
        Span.Builder builder = tracer.spanBuilder().name(OrderEventsListener.HANDLE_SPAN_NAME);
        OrderEvent event = message.getPayload();
        TraceParent traceParent = TraceParent.parse(event == null ? null : event.traceParent());
        if (!traceParent.isEmpty()) {
            builder.addLink(linkTo(traceParent));
        }
        return builder;
    }

    // The causing request lives in another service: a remote parent, referenced by a link, not by parenthood.
    private static Link linkTo(TraceParent traceParent) {
        SpanContext spanContext = SpanContext.createFromRemoteParent(
                traceParent.traceId(),
                traceParent.spanId(),
                traceParent.sampled() ? TraceFlags.getSampled() : TraceFlags.getDefault(),
                TraceState.getDefault());
        return new Link(OtelTraceContext.fromOtel(spanContext));
    }
}
