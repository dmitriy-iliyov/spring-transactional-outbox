package io.github.outbox.notification.consumer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Fails every insert of a notification for one order, from inside the service's own database: a trigger raises on
 * that insert, so the event fails the same way on every attempt and ends up in the dead letter topic.
 */
final class NotificationInsertFault implements AutoCloseable {

    private final JdbcClient jdbc;
    private final String name;

    private NotificationInsertFault(PostgreSQLContainer<?> postgres, long orderId) {
        this.jdbc = JdbcClient.create(new DriverManagerDataSource(
                postgres.getJdbcUrl(),
                postgres.getUsername(),
                postgres.getPassword()
        ));
        this.name = "batch_it_fault_%d".formatted(orderId);
        jdbc.sql("""
                CREATE FUNCTION %1$s() RETURNS trigger AS $$
                BEGIN
                    IF NEW.order_id = %2$d THEN
                        RAISE EXCEPTION 'injected failure of every notification for order %2$d';
                    END IF;
                    RETURN NEW;
                END
                $$ LANGUAGE plpgsql
                """.formatted(name, orderId)).update();
        jdbc.sql("CREATE TRIGGER %1$s BEFORE INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION %1$s()"
                .formatted(name)).update();
    }

    static NotificationInsertFault failEveryInsertFor(PostgreSQLContainer<?> postgres, long orderId) {
        return new NotificationInsertFault(postgres, orderId);
    }

    @Override
    public void close() {
        jdbc.sql("DROP TRIGGER IF EXISTS %1$s ON notifications".formatted(name)).update();
        jdbc.sql("DROP FUNCTION IF EXISTS %1$s()".formatted(name)).update();
    }
}
