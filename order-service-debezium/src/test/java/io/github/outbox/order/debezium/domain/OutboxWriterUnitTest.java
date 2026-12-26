package io.github.outbox.order.debezium.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.outbox.contract.OrderCreatedEvent;
import io.github.outbox.contract.OrderLine;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class OutboxWriterUnitTest {
    @Test
    void write_whenEventCannotBeSerialized_shouldFailWithoutInsertingRow() throws Exception {
        JdbcClient jdbc = mock(JdbcClient.class);
        ObjectMapper mapper = new ObjectMapper() {
            @Override
            public String writeValueAsString(Object value) throws JsonProcessingException {
                throw new JsonProcessingException("serialization failed") { };
            }
        };
        OrderCreatedEvent event = new OrderCreatedEvent(1, 2, List.of(new OrderLine("sku", 1, BigDecimal.ONE)),
                BigDecimal.ONE, Instant.parse("2026-01-01T00:00:00Z"), "c-1", null);
        OutboxWriter tested = new OutboxWriter(jdbc, mapper);

        assertThatThrownBy(() -> tested.write("order-created", 1, event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Could not serialize outbox event")
                .hasCauseInstanceOf(JsonProcessingException.class);
        verify(jdbc, never()).sql(org.mockito.ArgumentMatchers.anyString());
    }
}
