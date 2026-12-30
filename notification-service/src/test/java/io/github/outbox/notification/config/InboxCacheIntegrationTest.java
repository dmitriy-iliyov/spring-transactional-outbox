package io.github.outbox.notification.config;

import io.github.outbox.contract.OrderCancelledEvent;
import io.github.outbox.contract.OrderEvent;
import io.github.outbox.notification.consumer.OrderEventsListener;
import io.github.outbox.notification.support.RequiresDocker;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@RequiresDocker
@Testcontainers
@DirtiesContext
@SpringBootTest(properties = {
        "oncebox.inbox.cache.enabled=true",
        "oncebox.inbox.clean-up.ttl=2d",
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.admin.auto-create=false"
})
class InboxCacheIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void connections(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @Autowired
    private OrderEventsListener tested;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private MeterRegistry metrics;
    @Autowired
    private RedisCacheManager caches;

    @Test
    @DisplayName("IT onOrderEvent() when redelivered should hit Redis and store just one notification")
    void onOrderEvent_whenRedelivered_shouldHitRedisAndStoreOneNotification() {
        // given
        UUID id = UUID.randomUUID();
        Message<OrderEvent> message = message(id);
        double misses = cacheCount("miss");
        double hits = cacheCount("hit");
        tested.onOrderEvent(message);
        assertThat(cacheCount("miss")).isEqualTo(misses + 1);

        // when
        tested.onOrderEvent(message);

        // then
        assertThat(cacheCount("hit")).isEqualTo(hits + 1);
        assertOneNotification(id);
        assertThat(caches.getCacheNames()).containsExactly("notification-service-inbox");
        assertThat(caches.getCacheConfigurations().get("notification-service-inbox")
                .getTtlFunction().getTimeToLive(id, "")).isEqualTo(Duration.ofDays(2));
    }

    @Test
    @DisplayName("IT onOrderEvent() when Redis times out should deduplicate new events through PostgreSQL")
    void onOrderEvent_whenRedisTimesOut_shouldDeduplicateThroughPostgres() {
        // given
        UUID id = UUID.randomUUID();
        Message<OrderEvent> message = message(id);
        double misses = cacheCount("miss");
        double hits = cacheCount("hit");
        double rejected = count("inbox_events_total", "type", "rejected_duplicates");

        // when
        duringRedisOutage(() -> {
            tested.onOrderEvent(message);
            tested.onOrderEvent(message);
        });

        // then
        assertThat(cacheCount("miss")).isEqualTo(misses + 2);
        assertThat(cacheCount("hit")).isEqualTo(hits);
        assertThat(count("inbox_events_total", "type", "rejected_duplicates")).isEqualTo(rejected + 1);
        assertOneNotification(id);
    }

    @Test
    @DisplayName("IT onOrderEvent() when Redis recovers should resume cache hits without duplicate notifications")
    void onOrderEvent_whenRedisRecovers_shouldResumeCacheHits() {
        // given
        UUID id = UUID.randomUUID();
        Message<OrderEvent> message = message(id);
        tested.onOrderEvent(message);
        double misses = cacheCount("miss");
        double hits = cacheCount("hit");

        // when
        duringRedisOutage(() -> tested.onOrderEvent(message));
        assertThat(cacheCount("miss")).isEqualTo(misses + 1);
        assertThat(cacheCount("hit")).isEqualTo(hits);
        tested.onOrderEvent(message);
        assertThat(cacheCount("hit")).isEqualTo(hits + 1);

        // A fresh ID exercises both writes and reads after recovery.
        UUID freshId = UUID.randomUUID();
        Message<OrderEvent> fresh = message(freshId);
        tested.onOrderEvent(fresh);
        tested.onOrderEvent(fresh);

        // then
        assertThat(cacheCount("miss")).isEqualTo(misses + 2);
        assertThat(cacheCount("hit")).isEqualTo(hits + 2);
        assertOneNotification(id);
        assertOneNotification(freshId);
    }

    private void duringRedisOutage(Runnable deliveries) {
        var docker = REDIS.getDockerClient();
        String container = REDIS.getContainerId();
        docker.pauseContainerCmd(container).exec();
        try {
            deliveries.run();
        } finally {
            docker.unpauseContainerCmd(container).exec();
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    REDIS.execInContainer("redis-cli", "ping").getStdout().trim().equals("PONG"));
        }
    }

    private void assertOneNotification(UUID id) {
        assertThat(jdbc.sql("SELECT count(*) FROM notifications WHERE event_id = ?")
                .param(id).query(Long.class).single()).isOne();
    }

    private double cacheCount(String action) {
        return count("inbox_cache_action_total", "action_type", action);
    }

    private double count(String metric, String tag, String value) {
        var counter = metrics.find(metric).tag(tag, value).counter();
        return counter == null ? 0 : counter.count();
    }

    private static Message<OrderEvent> message(UUID id) {
        OrderEvent event = new OrderCancelledEvent(7L, 42L, Instant.parse("2026-11-14T10:15:30Z"), "c-1", null);
        return MessageBuilder.withPayload(event).setHeader("oncebox_event_id", id.toString()).build();
    }
}
