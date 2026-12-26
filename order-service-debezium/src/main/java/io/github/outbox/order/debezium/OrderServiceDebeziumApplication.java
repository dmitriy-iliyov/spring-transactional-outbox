package io.github.outbox.order.debezium;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OrderServiceDebeziumApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrderServiceDebeziumApplication.class, args);
    }
}
