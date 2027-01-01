package io.github.outbox.order.e2e;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Optional;
import java.util.UUID;

/**
 * Reads the outbox row of an order's event straight from the database - the one place where a failed send that
 * the outbox will retry is visible, since the API shows only the order.
 */
final class OutboxTable {

    private final JdbcClient jdbc;

    OutboxTable() {
        this.jdbc = JdbcClient.create(new DriverManagerDataSource(
                OrderEndToEndContainers.POSTGRES.getJdbcUrl(),
                OrderEndToEndContainers.POSTGRES.getUsername(),
                OrderEndToEndContainers.POSTGRES.getPassword()
        ));
    }

    Optional<Integer> retryCount(String eventType, long orderId) {
        return jdbc.sql("""
                        SELECT retry_count
                        FROM outbox_events
                        WHERE event_type = :eventType AND (payload::jsonb ->> 'orderId')::bigint = :orderId
                        """)
                .param("eventType", eventType)
                .param("orderId", orderId)
                .query(Integer.class)
                .optional();
    }

    void insertPendingEvent(UUID id) {
        jdbc.sql("""
                        INSERT INTO outbox_events (
                            id, status, event_type, payload_type, payload,
                            retry_count, next_retry_at, updated_at
                        )
                        VALUES (
                            :id, 'PENDING', 'order-created', 'application/json', '{}',
                            0, now() + interval '1 hour', now() - interval '6 minutes'
                        )
                        """)
                .param("id", id)
                .update();
    }

    void delete(UUID id) {
        jdbc.sql("""
                        DELETE FROM outbox_events
                        WHERE id = :id
                        """)
                .param("id", id)
                .update();
    }
}
