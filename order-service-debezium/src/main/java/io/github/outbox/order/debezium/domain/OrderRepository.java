package io.github.outbox.order.debezium.domain;

import io.github.outbox.order.debezium.api.OrderApi;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class OrderRepository {
    private final JdbcClient jdbc;

    public OrderRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    public OrderApi.Response create(long customerId, List<OrderApi.ItemRequest> items, Instant createdAt) {
        BigDecimal total = items.stream().map(item -> item.price().setScale(2).multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        long id = jdbc.sql("INSERT INTO orders (customer_id,status,total,created_at) VALUES (:customer,'CREATED',:total,:created) RETURNING id")
                .param("customer", customerId).param("total", total).param("created", Timestamp.from(createdAt)).query(Long.class).single();
        for (OrderApi.ItemRequest item : items) {
            jdbc.sql("INSERT INTO order_items (order_id,product_id,quantity,price) VALUES (:id,:product,:quantity,:price)")
                    .param("id", id).param("product", item.productId()).param("quantity", item.quantity())
                    .param("price", item.price().setScale(2)).update();
        }
        return new OrderApi.Response(id, customerId, "CREATED", total, createdAt, null, responses(items));
    }

    public Optional<OrderApi.Response> find(long id) {
        List<OrderApi.ItemResponse> items = jdbc.sql("SELECT product_id,quantity,price FROM order_items WHERE order_id=:id ORDER BY id")
                .param("id", id).query((rs, row) -> new OrderApi.ItemResponse(rs.getString(1), rs.getInt(2), rs.getBigDecimal(3))).list();
        return jdbc.sql("SELECT id,customer_id,status,total,created_at,cancelled_at FROM orders WHERE id=:id")
                .param("id", id).query((rs, row) -> new OrderApi.Response(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4),
                        rs.getTimestamp(5).toInstant(), rs.getTimestamp(6) == null ? null : rs.getTimestamp(6).toInstant(), items)).optional();
    }

    public Optional<OrderApi.Response> cancel(long id, Instant now) {
        int changed = jdbc.sql("UPDATE orders SET status='CANCELLED',cancelled_at=:now WHERE id=:id AND status='CREATED'")
                .param("now", Timestamp.from(now)).param("id", id).update();
        return changed == 1 ? find(id) : Optional.empty();
    }

    public boolean exists(long id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM orders WHERE id=:id)").param("id", id).query(Boolean.class).single();
    }

    private static List<OrderApi.ItemResponse> responses(List<OrderApi.ItemRequest> items) {
        return items.stream().map(item -> new OrderApi.ItemResponse(item.productId(), item.quantity(), item.price().setScale(2))).toList();
    }
}
