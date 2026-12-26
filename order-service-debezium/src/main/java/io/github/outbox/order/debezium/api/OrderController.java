package io.github.outbox.order.debezium.api;

import io.github.outbox.order.debezium.domain.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {
    private final OrderService service;
    public OrderController(OrderService service) { this.service = service; }

    @PostMapping
    public ResponseEntity<OrderApi.Response> create(
            @RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
            @Valid @RequestBody CreateRequest request) {
        OrderApi.Response order = service.create(request.toApi(), correlationId);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}").buildAndExpand(order.id()).toUri();
        return ResponseEntity.created(location).body(order);
    }

    @GetMapping("/{id}")
    public OrderApi.Response get(@PathVariable long id) { return service.get(id); }

    @PostMapping("/{id}/cancel")
    public OrderApi.Response cancel(@RequestHeader(value = "X-Correlation-Id", required = false) String correlationId,
                                    @PathVariable long id) { return service.cancel(id, correlationId); }

    public record CreateRequest(@NotNull(message = "customerId must not be null") @Positive(message = "customerId must be positive") Long customerId,
                                @NotEmpty(message = "items must not be empty") @Size(max = 50, message = "items must contain at most 50 entries")
                                List<@NotNull(message = "items must not contain null entries") @Valid ItemRequest> items) {
        OrderApi.CreateRequest toApi() { return new OrderApi.CreateRequest(customerId, items.stream().map(ItemRequest::toApi).toList()); }
    }
    public record ItemRequest(@NotBlank(message = "productId must not be blank") @Size(max = 64, message = "productId must be at most 64 characters") String productId,
                              @NotNull(message = "quantity must not be null") @Positive(message = "quantity must be positive")
                              @Max(value = 1000, message = "quantity must be at most 1000") Integer quantity,
                              @NotNull(message = "price must not be null") @DecimalMin(value = "0.00", message = "price must not be negative")
                              @Digits(integer = 12, fraction = 2, message = "price must have at most {integer} integer and {fraction} fraction digits") BigDecimal price) {
        OrderApi.ItemRequest toApi() { return new OrderApi.ItemRequest(productId, quantity, price); }
    }
}
