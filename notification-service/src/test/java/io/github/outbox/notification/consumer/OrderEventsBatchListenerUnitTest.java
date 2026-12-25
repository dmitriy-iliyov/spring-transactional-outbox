package io.github.outbox.notification.consumer;

import io.github.dmitriyiliyov.oncebox.core.inbox.EventIdExtractor;
import io.github.dmitriyiliyov.oncebox.core.inbox.IdempotentConsumer;
import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderEvent;
import io.github.outbox.notification.notification.NotificationService;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderEventsBatchListenerUnitTest {

    private static final UUID FIRST_EVENT_ID = UUID.fromString("0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID SECOND_EVENT_ID = UUID.fromString("0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c");
    private static final OrderEvent FIRST_EVENT = new OrderCancelledEvent(7L, 42L,
            Instant.parse("2026-11-14T10:15:30Z"), "c-1", null);
    private static final OrderEvent SECOND_EVENT = new OrderCancelledEvent(8L, 42L,
            Instant.parse("2026-11-14T10:15:30Z"), "c-2", null);

    private static final String TRACE_PARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    @Mock
    private NotificationService notificationService;

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    private Tracer tracer;

    private RecordingIdempotentConsumer idempotentConsumer;
    private OrderEventsBatchListener tested;

    @BeforeEach
    void setUp() {
        idempotentConsumer = new RecordingIdempotentConsumer();
        tested = new OrderEventsBatchListener(idempotentConsumer, notificationService, tracer);
    }

    @Test
    @DisplayName("UT onOrderEvents() when the events are new should notify about each of them under the id from its header")
    void onOrderEvents_whenEventsAreNew_shouldNotifyAboutEachOfThemUnderTheIdFromItsHeader() {        // when
        tested.onOrderEvents(List.of(message(FIRST_EVENT_ID, FIRST_EVENT), message(SECOND_EVENT_ID, SECOND_EVENT)));

        // then
        verify(notificationService).notify(FIRST_EVENT_ID, FIRST_EVENT);
        verify(notificationService).notify(SECOND_EVENT_ID, SECOND_EVENT);
    }

    @Test
    @DisplayName("UT onOrderEvents() when an event was consumed before should notify nobody about it")
    void onOrderEvents_whenEventWasConsumedBefore_shouldNotifyNobodyAboutIt() {
        // given
        idempotentConsumer.seen.add(FIRST_EVENT_ID);

        // when
        tested.onOrderEvents(List.of(message(FIRST_EVENT_ID, FIRST_EVENT), message(SECOND_EVENT_ID, SECOND_EVENT)));

        // then
        verify(notificationService).notify(SECOND_EVENT_ID, SECOND_EVENT);
        verify(notificationService, never()).notify(eq(FIRST_EVENT_ID), any());
    }

    @Test
    @DisplayName("UT onOrderEvents() when an event is handled should name it in the log context and clear it after")
    void onOrderEvents_whenEventIsHandled_shouldNameItInLogContextAndClearItAfter() {
        // given
        Map<String, String> duringNotification = new HashMap<>();
        when(notificationService.notify(eq(FIRST_EVENT_ID), any())).thenAnswer(invocation -> {
            duringNotification.putAll(MDC.getCopyOfContextMap());
            return Optional.empty();
        });

        // when
        tested.onOrderEvents(List.of(message(FIRST_EVENT_ID, FIRST_EVENT)));

        // then
        assertThat(duringNotification)
                .containsEntry("eventId", FIRST_EVENT_ID.toString())
                .containsEntry("orderId", "7")
                .containsEntry("customerId", "42");
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    @DisplayName("UT onOrderEvents() when the event carries a valid trace parent should link the handle span to the causing request")
    void onOrderEvents_whenEventCarriesValidTraceParent_shouldLinkHandleSpanToTheCausingRequest() {
        // given
        OrderEvent tracedEvent = new OrderCancelledEvent(7L, 42L, Instant.parse("2026-11-14T10:15:30Z"),
                "c-1", TRACE_PARENT);

        // when
        tested.onOrderEvents(List.of(message(FIRST_EVENT_ID, tracedEvent)));

        // then
        Span.Builder spanBuilder = tracer.spanBuilder().name(OrderEventsListener.HANDLE_SPAN_NAME);
        verify(spanBuilder).addLink(ArgumentMatchers.argThat(link ->
                link instanceof Link
                        && "4bf92f3577b34da6a3ce929d0e0e4736".equals(link.getTraceContext().traceId())
                        && "00f067aa0ba902b7".equals(link.getTraceContext().spanId())));
    }

    @Test
    @DisplayName("UT onOrderEvents() when the second event fails should store the first and report the failing index")
    void onOrderEvents_whenSecondEventFails_shouldStoreTheFirstAndReportTheFailingIndex() {
        // given
        // the first event succeeds; only the second one fails. Without this stub the
        // strict stubs of MockitoExtension reject the first notify() call, because the
        // only stubbing would be the one for the second event.
        when(notificationService.notify(FIRST_EVENT_ID, FIRST_EVENT)).thenReturn(Optional.empty());
        doThrow(new IllegalStateException("insert failed"))
                .when(notificationService).notify(SECOND_EVENT_ID, SECOND_EVENT);

        // when / then
        assertThatThrownBy(() -> tested.onOrderEvents(
                List.of(message(FIRST_EVENT_ID, FIRST_EVENT), message(SECOND_EVENT_ID, SECOND_EVENT))))
                .isInstanceOf(BatchListenerFailedException.class)
                .satisfies(exception -> assertThat(((BatchListenerFailedException) exception).getIndex())
                        .isEqualTo(1));
        // the first event is handled twice: once in the batch, which rolls back, and once on its own
        verify(notificationService, times(2)).notify(FIRST_EVENT_ID, FIRST_EVENT);
    }

    @Test
    @DisplayName("UT onOrderEvents() when every event fails should report the first index and notify nobody twice")
    void onOrderEvents_whenEveryEventFails_shouldReportTheFirstIndex() {
        // given
        doThrow(new IllegalStateException("insert failed"))
                .when(notificationService).notify(eq(FIRST_EVENT_ID), any());

        // when / then
        assertThatThrownBy(() -> tested.onOrderEvents(
                List.of(message(FIRST_EVENT_ID, FIRST_EVENT), message(SECOND_EVENT_ID, SECOND_EVENT))))
                .isInstanceOf(BatchListenerFailedException.class)
                .satisfies(exception -> assertThat(((BatchListenerFailedException) exception).getIndex())
                        .isEqualTo(0));
        verify(notificationService, never()).notify(eq(SECOND_EVENT_ID), any());
    }

    private static Message<OrderEvent> message(UUID eventId, OrderEvent event) {
        return MessageBuilder.withPayload(event).setHeader("oncebox_event_id", eventId.toString()).build();
    }

    /**
     * Runs the operation for ids it has not seen and skips the ones it has, as the inbox does. A batch whose
     * operation fails marks none of its ids: the batch transaction rolls back with them.
     */
    private static final class RecordingIdempotentConsumer implements IdempotentConsumer {

        private final Set<UUID> seen = new HashSet<>();

        @Override
        public void consume(UUID eventId, Runnable operation) {
            if (seen.add(eventId)) {
                operation.run();
            }
        }

        @Override
        public <T> void consume(T message, EventIdExtractor<T> idExtractor, Consumer<T> operation) {
            consume(idExtractor.extract(message), () -> operation.accept(message));
        }

        @Override
        public void consume(Set<UUID> ids, Consumer<Set<UUID>> operation) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> void consume(List<T> messages, EventIdExtractor<T> idExtractor, Consumer<List<T>> operation) {
            List<T> unseen = messages.stream()
                    .filter(message -> !seen.contains(idExtractor.extract(message)))
                    .toList();
            operation.accept(unseen);
            unseen.forEach(message -> seen.add(idExtractor.extract(message)));
        }
    }
}
