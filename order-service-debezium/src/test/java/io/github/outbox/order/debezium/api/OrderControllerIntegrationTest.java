package io.github.outbox.order.debezium.api;

import io.github.outbox.order.debezium.domain.OrderAlreadyCancelledException;
import io.github.outbox.order.debezium.domain.OrderNotFoundException;
import io.github.outbox.order.debezium.domain.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(OrderController.class)
class OrderControllerIntegrationTest {
    @Autowired MockMvc mvc;
    @MockitoBean OrderService service;

    @Test
    void create_whenValid_shouldReturnCreatedAndLocation() throws Exception {
        when(service.create(any(), eq("c-1"))).thenReturn(new OrderApi.Response(7, 42, "CREATED", new java.math.BigDecimal("21.00"),
                java.time.Instant.parse("2026-11-14T10:15:30Z"), null, java.util.List.of()));
        mvc.perform(post("/api/v1/orders").header("X-Correlation-Id", "c-1").contentType("application/json")
                        .content("{\"customerId\":42,\"items\":[{\"productId\":\"sku\",\"quantity\":2,\"price\":10.50}]}"))
                .andExpect(status().isCreated()).andExpect(header().string("Location", "http://localhost/api/v1/orders/7"));
    }

    @Test
    void get_whenMissing_shouldReturnNotFoundProblem() throws Exception {
        when(service.get(99)).thenThrow(new OrderNotFoundException(99));
        mvc.perform(get("/api/v1/orders/99")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://spring-transactional-outbox/errors/order-not-found"));
    }

    @Test
    void get_whenPresent_shouldReturnOrder() throws Exception {
        when(service.get(7)).thenReturn(new OrderApi.Response(7, 42, "CREATED", new java.math.BigDecimal("21.00"),
                java.time.Instant.parse("2026-11-14T10:15:30Z"), null, java.util.List.of()));
        mvc.perform(get("/api/v1/orders/7")).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(7));
    }

    @Test
    void cancel_whenSuccessful_shouldReturnCancelledOrderAndForwardCorrelationId() throws Exception {
        when(service.cancel(7, "c-2")).thenReturn(new OrderApi.Response(7, 42, "CANCELLED", new java.math.BigDecimal("21.00"),
                java.time.Instant.parse("2026-11-14T10:15:30Z"), java.time.Instant.parse("2026-11-14T10:16:30Z"), java.util.List.of()));
        mvc.perform(post("/api/v1/orders/7/cancel").header("X-Correlation-Id", "c-2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        verify(service).cancel(7, "c-2");
    }

    @Test
    void cancel_whenAlreadyCancelled_shouldReturnConflictProblem() throws Exception {
        when(service.cancel(7, null)).thenThrow(new OrderAlreadyCancelledException(7));
        mvc.perform(post("/api/v1/orders/7/cancel")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://spring-transactional-outbox/errors/order-already-cancelled"));
    }

    @Test
    void create_whenInvalid_shouldReturnValidationProblem() throws Exception {
        mvc.perform(post("/api/v1/orders").contentType("application/json").content("{\"customerId\":0,\"items\":[]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value("https://spring-transactional-outbox/errors/validation"))
                .andExpect(jsonPath("$.errors").isArray());
    }
}
