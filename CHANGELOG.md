# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-12-02

The first release: an order service that publishes its events through a transactional outbox, a notification
service that consumes them through a transactional inbox, both built on
[oncebox](https://github.com/dmitriy-iliyov/oncebox) 2.0.0, with Docker images, compose stacks and monitoring.

### Added

- `order-service`: orders API (create, read, cancel) with RFC 9457 problem details and an OpenAPI description;
  `order-created` published with `OutboxPublisher`, `order-cancelled` with `@OutboxPublish`, both in the
  transaction of the change; per-type polling, retries and backoff; stuck recovery; the outbox DLQ with its REST
  API; scheduled clean-up of processed and resolved events.
- `notification-service`: one notification per event through the `@TransactionalConsumer` inbox, duplicates
  skipped; transient failures retried while they last, repeating ones parked on `order-events-dlt`, unreadable
  records parked at once; notifications API; scheduled inbox clean-up.
- `events-contract`: the sealed `OrderEvent` with its records, shared by both services.
- Rate limits (global, per address, per customer) and a bulkhead on order creation, answered with `429` and `503`.
- Prometheus metrics of both services with the oncebox outbox and inbox metrics; Kafka health indicators; JSON logs
  with request and consumer context; OpenTelemetry tracing, the trace context carried with each event.
- Unit, integration and end-to-end tests on PostgreSQL and Kafka in Testcontainers, with Kafka and database outage,
  redelivery and dead letter scenarios; an 80% line coverage threshold per module.
- Dockerfiles for both services; `docker-compose.yml` with the infrastructure and `docker/compose.servlet.yml` with
  the whole system; an observability profile with Prometheus, PostgreSQL exporters, Grafana with the Outbox, Inbox,
  Orders and notifications, PostgreSQL and Traces dashboards, Tempo, Fluent Bit and OpenSearch with OpenSearch
  Dashboards.
- Gatling load test of order creation with smoke, steady and peak profiles.
- CI with the build, Codecov and a Gatling smoke run; Docker images published to GHCR and GitHub Releases with the
  compose files on every version tag.
- Order creation returns the correlation id of the request in `X-Correlation-Id`
  ([#31](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/31) by
  [@viniciusscience](https://github.com/viniciusscience)).
- The notification service refuses a second notification for the same event with a unique event id
  ([#36](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/36) by
  [@viniciusscience](https://github.com/viniciusscience)).
- A notification can be read by its id
  ([#39](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/39) by
  [@ofekf15](https://github.com/ofekf15)).
- The handling of an order event links to the trace of the request that caused it
  ([6c1c3ad](https://github.com/dmitriy-iliyov/spring-transactional-outbox/commit/6c1c3ad) by DeviousCardi).
- An outbox health indicator reports a stalled outbox on `/actuator/health`
  ([#67](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/67) by
  [@liango2](https://github.com/liango2)).
- `.editorconfig` matching the code style
  ([#38](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/38) by
  [@Ashfaq-Riyaldeen](https://github.com/Ashfaq-Riyaldeen)).

### Changed

- Spring Boot 3.5.16 ([#70](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/70) by
  [@ashen829](https://github.com/ashen829)).
- Gatling 3.16.1 ([#32](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/32) by
  [@onlykushalll](https://github.com/onlykushalll)).
- The build enforces Java 21 and Maven 3.9
  ([#41](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/41) by
  [@Ashfaq-Riyaldeen](https://github.com/Ashfaq-Riyaldeen)).

### Documentation

- README with the approach, the delivery guarantees, a quick start on the compose stack, observability and load
  testing; architecture, observability and logging guides under `docs/`; contributing guide.
- Order item fields described in the OpenAPI document
  ([#15](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/15) by
  [@prasanm1423](https://github.com/prasanm1423)).
- The `400`, `404` and `409` answers of order cancellation in OpenAPI
  ([#19](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/19) by
  [@liango2](https://github.com/liango2)).
- The `429` answer of order creation in OpenAPI
  ([#40](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/40) by
  [@Ashfaq-Riyaldeen](https://github.com/Ashfaq-Riyaldeen)).
- The notifications API documented like the orders API
  ([#43](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/43) by
  [@Ashfaq-Riyaldeen](https://github.com/Ashfaq-Riyaldeen)).
- Events contract README with the events as they travel
  ([#68](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/68) by
  [@Tanishsahu13](https://github.com/Tanishsahu13)).

### Tests

- Validation of the consumer properties of the notification service
  ([#17](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/17) by
  [@liango2](https://github.com/liango2)).
- The `500` answer of the notifications API keeps the cause's message to itself
  ([#18](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/18) by
  [@liango2](https://github.com/liango2)).
- Null checks of `OrderLine`
  ([#37](https://github.com/dmitriy-iliyov/spring-transactional-outbox/pull/37) by
  [@viniciusscience](https://github.com/viniciusscience)).

[Unreleased]: https://github.com/dmitriy-iliyov/spring-transactional-outbox/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/dmitriy-iliyov/spring-transactional-outbox/releases/tag/v0.1.0
