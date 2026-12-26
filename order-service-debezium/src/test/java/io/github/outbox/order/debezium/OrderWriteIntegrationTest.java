package io.github.outbox.order.debezium;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.outbox.contract.OrderEventTypes;
import io.github.outbox.order.debezium.api.OrderApi;
import io.github.outbox.order.debezium.domain.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class OrderWriteIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired OrderService service;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void clearTables() {
        jdbc.sql("TRUNCATE outbox, order_items, orders RESTART IDENTITY CASCADE").update();
    }

    @Test
    void create_whenSuccessful_shouldStoreOrderAndCreatedEvent() throws Exception {
        OrderApi.Response order = service.create(request(), "checkout-1");
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE id=:id").param("id", order.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE aggregateid=:id").param("id", String.valueOf(order.id())).query(Long.class).single()).isEqualTo(1);
        assertOutbox(order.id(), OrderEventTypes.ORDER_CREATED, "checkout-1");
    }

    @Test
    void get_whenOrderIsCreated_shouldReturnNullCancellationTime() {
        OrderApi.Response created = service.create(request(), "checkout-get");
        OrderApi.Response loaded = service.get(created.id());
        assertThat(loaded.cancelledAt()).isNull();
        assertThat(loaded.items()).hasSize(1);
    }

    @Test
    void get_whenOrderDoesNotExist_shouldReportNotFound() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.get(999))
                .isInstanceOf(io.github.outbox.order.debezium.domain.OrderNotFoundException.class);
    }

    @Test
    void cancel_whenCreated_shouldStoreCancelledEvent() throws Exception {
        OrderApi.Response created = service.create(request(), "checkout-2");
        OrderApi.Response cancelled = service.cancel(created.id(), "cancel-2");
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE aggregateid=:id").param("id", String.valueOf(created.id())).query(Long.class).single()).isEqualTo(2);
        JsonNode payload = payload(OrderEventTypes.ORDER_CANCELLED);
        assertThat(payload.get("orderId").asLong()).isEqualTo(created.id());
        assertThat(payload.get("correlationId").asText()).isEqualTo("cancel-2");
    }

    @Test
    void cancel_whenOrderIsAlreadyCancelled_shouldNotAddAnotherEvent() {
        OrderApi.Response created = service.create(request(), "checkout-3");
        service.cancel(created.id(), "cancel-3");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.cancel(created.id(), "cancel-again"))
                .isInstanceOf(io.github.outbox.order.debezium.domain.OrderAlreadyCancelledException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox WHERE aggregateid=:id")
                .param("id", String.valueOf(created.id())).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void cancel_whenOrderDoesNotExist_shouldReportNotFound() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.cancel(999, "cancel-missing"))
                .isInstanceOf(io.github.outbox.order.debezium.domain.OrderNotFoundException.class);
    }

    @Test
    void create_whenCorrelationIdIsBlank_shouldGenerateCorrelationId() throws Exception {
        OrderApi.Response order = service.create(request(), " ");
        JsonNode payload = payload(OrderEventTypes.ORDER_CREATED);
        assertThat(payload.get("correlationId").asText()).isNotBlank();
        assertThat(payload.get("orderId").asLong()).isEqualTo(order.id());
    }

    @Test
    void create_whenCorrelationIdIsNull_shouldGenerateCorrelationId() throws Exception {
        service.create(request(), null);
        assertThat(payload(OrderEventTypes.ORDER_CREATED).get("correlationId").asText()).isNotBlank();
    }

    @Test
    void create_whenTransactionRolledBack_shouldStoreNeitherOrderNorEvent() {
        transactions.executeWithoutResult(status -> {
            service.create(request(), "rollback");
            status.setRollbackOnly();
        });
        assertThat(jdbc.sql("SELECT count(*) FROM orders").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox").query(Long.class).single()).isZero();
    }

    private void assertOutbox(long id, String expectedType, String correlationId) throws Exception {
        UUID eventId = jdbc.sql("SELECT id FROM outbox WHERE aggregateid=:id AND type=:type")
                .param("id", String.valueOf(id)).param("type", expectedType).query(UUID.class).single();
        assertThat(eventId).isNotNull();
        JsonNode payload = payload(expectedType);
        assertThat(payload.get("orderId").asLong()).isEqualTo(id);
        assertThat(payload.get("customerId").asLong()).isEqualTo(1001);
        assertThat(payload.get("correlationId").asText()).isEqualTo(correlationId);
        assertThat(payload.get("lines").get(0).get("price").decimalValue()).isEqualByComparingTo("10.50");
    }

    private JsonNode payload(String type) throws Exception {
        String json = jdbc.sql("SELECT payload::text FROM outbox WHERE type=:type ORDER BY ctid DESC LIMIT 1")
                .param("type", type).query(String.class).single();
        return mapper.readTree(json);
    }

    private static OrderApi.CreateRequest request() {
        return new OrderApi.CreateRequest(1001L, List.of(new OrderApi.ItemRequest("sku-1", 2, new BigDecimal("10.50"))));
    }
}
