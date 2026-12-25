package io.github.outbox.notification.consumer;

import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderCreatedEvent;
import io.github.outbox.contract.OrderEventTypes;
import io.github.outbox.contract.OrderLine;
import io.github.outbox.notification.NotificationServiceApplication;
import io.github.outbox.notification.support.RequiresDocker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Runs the notification service as in production over Testcontainers Postgres and Kafka, with
 * {@code spring.kafka.listener.type=batch}: the batch listener, not the record listener, consumes the events.
 * Whether the events of one test arrive in one batch or in several is up to Kafka's polling, so every assertion
 * holds either way: duplicates are stored once, and a poison event goes to the dead letter topic while the other
 * events of its batch are stored.
 */
@SpringBootTest(classes = NotificationServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@RequiresDocker
class OrderEventsBatchListenerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("notifications")
            .withUsername("notifications")
            .withPassword("notifications");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.1");

    private static final String TOPIC = "order-events";
    private static final String DEAD_LETTER_TOPIC = "order-events-dlt";
    private static final Instant OCCURRED_AT = Instant.parse("2026-11-14T10:15:30Z");
    private static final Duration DELIVERY = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(200);
    private static final Duration QUIET = Duration.ofSeconds(3);

    private final JdbcClient jdbc = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(),
            POSTGRES.getUsername(),
            POSTGRES.getPassword()
    ));

    private BatchOrderEventsPublisher orderService;
    private BatchDeadLetterProbe deadLetters;
    private NotificationInsertFault fault;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("app.kafka.order-events-topic", () -> TOPIC);
        registry.add("spring.kafka.listener.type", () -> "batch");
        registry.add("app.kafka.retries", () -> "1");
        registry.add("app.kafka.retry-interval", () -> "200ms");
        registry.add("app.kafka.transient-retry.initial-interval", () -> "200ms");
        registry.add("app.kafka.transient-retry.max-interval", () -> "1s");
        // the cleanup runs every few seconds; the TTL keeps the ids of the other cases far from its reach
        registry.add("oncebox.inbox.clean-up.ttl", () -> "1h");
        registry.add("oncebox.inbox.clean-up.polling.initial-delay", () -> "1s");
        registry.add("oncebox.inbox.clean-up.polling.min-fixed-delay", () -> "500ms");
        registry.add("oncebox.inbox.clean-up.polling.max-fixed-delay", () -> "2s");
    }

    @BeforeEach
    void setUp() {
        orderService = new BatchOrderEventsPublisher(KAFKA.getBootstrapServers(), TOPIC);
        deadLetters = new BatchDeadLetterProbe(KAFKA.getBootstrapServers(), DEAD_LETTER_TOPIC);
    }

    @AfterEach
    void tearDown() {
        if (fault != null) {
            fault.close();
            fault = null;
        }
        deadLetters.close();
        orderService.close();
    }

    @Test
    @DisplayName("IT batch when a batch holds a duplicate should store each notification once")
    void batch_whenBatchHoldsADuplicate_shouldStoreEachNotificationOnce() {
        // given
        long orderId = newOrderId();
        UUID eventId = UUID.randomUUID();

        // when
        orderService.publish(eventId, OrderEventTypes.ORDER_CREATED, created(orderId));
        orderService.publish(eventId, OrderEventTypes.ORDER_CREATED, created(orderId));
        orderService.publish(UUID.randomUUID(), OrderEventTypes.ORDER_CREATED, created(orderId));

        // then
        await().atMost(DELIVERY).pollInterval(POLL_INTERVAL)
                .until(() -> notifications(orderId) == 2);
        await().during(QUIET).atMost(QUIET.plusSeconds(5)).pollInterval(POLL_INTERVAL)
                .until(() -> notifications(orderId) == 2);
    }

    @Test
    @DisplayName("IT batch when the same event arrives in two batches should store it once")
    void batch_whenSameEventArrivesInTwoBatches_shouldStoreItOnce() {
        // given
        long orderId = newOrderId();
        UUID eventId = UUID.randomUUID();

        // when
        orderService.publish(eventId, OrderEventTypes.ORDER_CREATED, created(orderId));

        // then
        await().atMost(DELIVERY).pollInterval(POLL_INTERVAL)
                .until(() -> notifications(orderId) == 1);

        // when
        orderService.publish(eventId, OrderEventTypes.ORDER_CREATED, created(orderId));

        // then
        await().during(QUIET).atMost(QUIET.plusSeconds(5)).pollInterval(POLL_INTERVAL)
                .until(() -> notifications(orderId) == 1);
    }

    @Test
    @DisplayName("IT batch when a poison event sits in the middle should send it to the dead letter topic and store the others")
    void batch_whenAPoisonEventSitsInTheMiddle_shouldSendItToTheDeadLetterTopicAndStoreTheOthers() {
        // given
        long orderId = newOrderId();
        long poisonOrderId = newOrderId();
        String marker = "poison-" + UUID.randomUUID();
        fault = NotificationInsertFault.failEveryInsertFor(POSTGRES, poisonOrderId);

        // when
        orderService.publish(UUID.randomUUID(), OrderEventTypes.ORDER_CREATED, created(orderId));
        orderService.publish(UUID.randomUUID(), OrderEventTypes.ORDER_CANCELLED,
                new OrderCancelledEvent(poisonOrderId, 42L, OCCURRED_AT, marker, null));
        orderService.publish(UUID.randomUUID(), OrderEventTypes.ORDER_CANCELLED,
                new OrderCancelledEvent(orderId, 42L, OCCURRED_AT.plusSeconds(60), "c-2", null));

        // then
        await().atMost(DELIVERY).pollInterval(POLL_INTERVAL)
                .until(() -> deadLetters.containing(marker).size() == 1);
        await().atMost(DELIVERY).pollInterval(POLL_INTERVAL)
                .until(() -> notifications(orderId) == 2);
        assertThat(notifications(poisonOrderId)).isZero();
    }

    private long notifications(long orderId) {
        return jdbc.sql("SELECT count(*) FROM notifications WHERE order_id = :orderId")
                .param("orderId", orderId)
                .query(Long.class)
                .single();
    }

    private static OrderCreatedEvent created(long orderId) {
        return new OrderCreatedEvent(orderId, 42L, List.of(new OrderLine("SKU-1", 1, BigDecimal.TEN)),
                BigDecimal.TEN, OCCURRED_AT, "c-1", null);
    }

    // IT state is never cleaned, so every case works with orders of its own.
    private static long newOrderId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    }
}
