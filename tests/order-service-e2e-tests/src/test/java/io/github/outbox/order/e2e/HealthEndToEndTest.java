package io.github.outbox.order.e2e;

import io.github.outbox.order.e2e.OrderApi.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class HealthEndToEndTest extends OrderServiceEndToEndTestBase {

    HealthEndToEndTest(@LocalServerPort int port) {
        super(port);
    }

    @Test
    @DisplayName("E2E GET /actuator/health when Kafka answers should report the kafka component up")
    void health_whenKafkaAnswers_shouldReportKafkaComponentUp() {
        // when
        Response health = api.health("");

        // then
        assertThat(health.status()).as(health.body()).isEqualTo(200);
        assertThat(health.json().at("/components/kafka/status").asText()).as(health.body()).isEqualTo("UP");
        assertThat(health.json().at("/components/db/status").asText()).as(health.body()).isEqualTo("UP");
    }

    @Test
    @DisplayName("E2E GET /actuator/health when Kafka is away should report it down and stay ready for orders")
    void health_whenKafkaIsAway_shouldReportItDownAndStayReady() {
        // given
        OrderEndToEndContainers.pauseKafka();
        try {
            // when / then
            Waits.awaitDelivery().untilAsserted(() -> {
                Response health = api.health("");
                assertThat(health.json().at("/components/kafka/status").asText()).as(health.body())
                        .isEqualTo("DOWN");
            });
            Response readiness = api.health("/readiness");
            assertThat(readiness.status()).as(readiness.body()).isEqualTo(200);
            assertThat(readiness.json().at("/status").asText()).as(readiness.body()).isEqualTo("UP");
            assertThat(readiness.json().at("/components/kafka").isMissingNode()).as(readiness.body()).isTrue();
        } finally {
            OrderEndToEndContainers.unpauseKafka();
        }
    }

    @Test
    @DisplayName("E2E outbox can be out of service while the application stays ready")
    void health_whenOutboxHasOldPendingEvent_shouldStayReady() {
        // given
        UUID eventId = UUID.randomUUID();
        OutboxTable outbox = new OutboxTable();

        try {
            outbox.insertPendingEvent(eventId);

            // when
            Response health = api.health("");

            // then
            assertThat(health.json().at("/components/outbox/status").asText())
                    .as(health.body())
                    .isEqualTo("OUT_OF_SERVICE");

            // when
            Response readiness = api.health("/readiness");

            // then
            assertThat(readiness.status()).as(readiness.body()).isEqualTo(200);
            assertThat(readiness.json().at("/status").asText())
                    .as(readiness.body())
                    .isEqualTo("UP");
        } finally {
            outbox.delete(eventId);
        }
    }
}
