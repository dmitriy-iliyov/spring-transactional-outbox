package io.github.outbox.notification.consumer;

import io.github.outbox.contract.OrderCreatedEvent;
import io.github.outbox.contract.OrderEvent;
import io.github.outbox.contract.OrderLine;
import io.github.outbox.notification.support.RequiresDocker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the whole notification service with the inbox cache on, against PostgreSQL and Redis, and hands events to
 * the listener directly: the Kafka listener containers are not started, the inbox and the cache are real.
 */
@Testcontainers
@RequiresDocker
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class InboxCacheIntegrationTest {

    private static final String CACHE_NAME = "notification-service-inbox";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("oncebox.inbox.cache.enabled", () -> "true");
        registry.add("app.inbox-cache.ttl", () -> "1h");
        registry.add("spring.kafka.listener.auto-startup", () -> "false");
        registry.add("spring.kafka.admin.auto-create", () -> "false");
    }

    @Autowired
    private OrderEventsListener tested;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MeterRegistry meterRegistry;

    @Test
    @DisplayName("IT onOrderEvent() when the same event is delivered twice should notify once and answer the duplicate from the cache")
    void onOrderEvent_whenSameEventIsDeliveredTwice_shouldNotifyOnceAndAnswerTheDuplicateFromTheCache() {
        // given
        UUID eventId = UUID.randomUUID();
        Message<OrderEvent> message = message(eventId, event());
        double hitsBefore = cacheActions("hit");
        double missesBefore = cacheActions("miss");

        // when
        tested.onOrderEvent(message);
        tested.onOrderEvent(message);

        // then
        assertThat(notificationsFor(eventId)).isEqualTo(1);
        assertThat(cacheActions("miss") - missesBefore).isEqualTo(1);
        assertThat(cacheActions("hit") - hitsBefore).isEqualTo(1);
    }

    @Test
    @DisplayName("IT onOrderEvent() when an event is handled should cache its id under the service-scoped name with the configured TTL")
    void onOrderEvent_whenEventIsHandled_shouldCacheItsIdUnderTheServiceScopedNameWithTheConfiguredTtl() {
        // given
        UUID eventId = UUID.randomUUID();

        // when
        tested.onOrderEvent(message(eventId, event()));

        // then
        String key = CACHE_NAME + "::" + eventId;
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isPositive().isLessThanOrEqualTo(3600);
    }

    @Test
    @DisplayName("IT onOrderEvent() when the cache forgot a handled event should still skip it through the inbox table")
    void onOrderEvent_whenCacheForgotHandledEvent_shouldStillSkipItThroughTheInboxTable() {
        // given
        UUID eventId = UUID.randomUUID();
        Message<OrderEvent> message = message(eventId, event());
        tested.onOrderEvent(message);
        redis.delete(CACHE_NAME + "::" + eventId);

        // when
        tested.onOrderEvent(message);

        // then
        assertThat(notificationsFor(eventId)).isEqualTo(1);
    }

    @Test
    @DisplayName("IT onOrderEvent() when the same payload arrives under two event ids should notify twice")
    void onOrderEvent_whenSamePayloadArrivesUnderTwoEventIds_shouldNotifyTwice() {
        // given
        OrderEvent event = event();
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();

        // when
        tested.onOrderEvent(message(firstId, event));
        tested.onOrderEvent(message(secondId, event));

        // then
        assertThat(notificationsFor(firstId)).isEqualTo(1);
        assertThat(notificationsFor(secondId)).isEqualTo(1);
    }

    private long notificationsFor(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM notifications WHERE event_id = ?")
                .param(eventId)
                .query(Long.class)
                .single();
    }

    private double cacheActions(String actionType) {
        Counter counter = meterRegistry.find("inbox_cache_action_total").tag("action_type", actionType).counter();
        return counter == null ? 0 : counter.count();
    }

    private static OrderEvent event() {
        long orderId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        return new OrderCreatedEvent(orderId, 1001L,
                List.of(new OrderLine("sku-1", 2, new BigDecimal("10.50"))),
                new BigDecimal("21.00"), Instant.parse("2026-11-14T10:15:30Z"), "checkout-1", null);
    }

    private static Message<OrderEvent> message(UUID eventId, OrderEvent event) {
        return MessageBuilder.withPayload(event).setHeader("oncebox_event_id", eventId.toString()).build();
    }
}
