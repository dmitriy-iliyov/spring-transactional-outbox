package io.github.outbox.order.debezium.domain;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.outbox.contract.OrderEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Component
public class OutboxWriter {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public OutboxWriter(JdbcClient jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID write(String type, long orderId, OrderEvent event) {
        UUID id = UUID.randomUUID();
        try {
            String payload = mapper.writeValueAsString(event);
            jdbc.sql("INSERT INTO outbox (id,aggregatetype,aggregateid,type,payload) VALUES (:id,'order',:aggregate,:type,CAST(:payload AS JSONB))")
                    .param("id", id).param("aggregate", String.valueOf(orderId)).param("type", type)
                    .param("payload", payload).update();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize outbox event", ex);
        }
        return id;
    }
}
