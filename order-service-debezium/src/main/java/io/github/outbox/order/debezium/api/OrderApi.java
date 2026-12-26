package io.github.outbox.order.debezium.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class OrderApi {
    private OrderApi() { }

    public record CreateRequest(Long customerId, List<ItemRequest> items) { }
    public record ItemRequest(String productId, Integer quantity, BigDecimal price) { }
    public record ItemResponse(String productId, int quantity, BigDecimal price) { }
    public record Response(long id, long customerId, String status, BigDecimal total,
                           Instant createdAt, Instant cancelledAt, List<ItemResponse> items) { }
}
