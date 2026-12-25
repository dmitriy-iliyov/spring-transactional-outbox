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
        OrderEvent event = new OrderCancelledEvent(7L, 42L, Instant.parse("2026-11-14T10:15:30Z"), "c-1", null);
        Message<OrderEvent> message = MessageBuilder.withPayload(event)
                .setHeader("oncebox_event_id", id.toString()).build();
        tested.onOrderEvent(message);
        assertThat(metrics.get("inbox_cache_action_total").tag("action_type", "miss").counter().count()).isOne();

        // when
        tested.onOrderEvent(message);

        // then
        assertThat(metrics.get("inbox_cache_action_total").tag("action_type", "hit").counter().count()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM notifications WHERE event_id = ?")
                .param(id).query(Long.class).single()).isOne();
        assertThat(caches.getCacheNames()).containsExactly("notification-service-inbox");
        assertThat(caches.getCacheConfigurations().get("notification-service-inbox")
                .getTtlFunction().getTimeToLive(id, "")).isEqualTo(Duration.ofDays(2));
    }
}
