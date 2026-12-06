# Architecture

How the two services are put together: what runs where, which transaction covers what, and where each setting
lives. The [README](../README.md) explains *why* an outbox and an inbox; this guide is for changing the code.

## Contents

- [System overview](#system-overview)
- [order-service](#order-service)
- [The life of an outbox event](#the-life-of-an-outbox-event)
- [notification-service](#notification-service)
- [Kafka](#kafka)
- [Data model](#data-model)
- [Health and readiness](#health-and-readiness)
- [Configuration](#configuration)
- [Design decisions](#design-decisions)

## System overview

![Architecture: order-service, Kafka and notification-service](images/architecture.png)

| Component | Runs | Owns |
|---|---|---|
| `order-service` | Spring MVC on Tomcat, port 8080 | the `orders` database: orders, their items, the outbox and its DLQ |
| `notification-service` | Spring MVC on Tomcat, port 8081, one Kafka consumer group | the `notifications` database: notifications and the inbox |
| Kafka | one topic `order-events` with 3 partitions, and `order-events-dlt` | nothing persistent beyond the topics' retention |
| `events-contract` | a library both services depend on | the sealed `OrderEvent` and its records, the event type names |

The services share no database and never call each other: the only way from one to the other is an event on
`order-events`. Each service can be deployed, scaled and restarted on its own.

## order-service

### A request, from the socket to the commit

```mermaid
flowchart LR
    R[HTTP request] --> F[CorrelationIdFilter]
    F --> L[rate limit interceptor<br/>global, per address]
    L --> B[bulkhead interceptor]
    B --> C[OrderController]
    C --> S["OrderService<br/>@Transactional"]
    S --> Repo[OrderRepository<br/>JdbcClient]
    S --> P[OutboxPublisher /<br/>@OutboxPublish]
    Repo --> DB[(orders DB)]
    P --> DB
```

1. **`CorrelationIdFilter`** takes `X-Correlation-Id` from the request or generates one, puts it in the MDC and echoes
   it in the response.
2. **`OrderCreationRateLimitInterceptor`** applies the global and the per-address limits of order creation;
   **`OrderCreationBulkheadInterceptor`** caps how many creations run at once, so a burst waits for a database
   connection in a short queue rather than in Hikari. Both only look at `POST /api/v1/orders`, and both throw, so a
   refusal is answered by the advice like every other error (`429`, `503`).
3. **`OrderController`** binds and validates the request and hands it to the service; nothing else.
4. **`OrderService`** opens the transaction. Creating an order applies the per-customer limit (it needs the body),
   stores the order and its items, and writes `order-created` with `OutboxPublisher.publish(...)`. Cancelling an
   order calls `OrderCancellation`, which runs only inside that transaction (`Propagation.MANDATORY`) and writes
   `order-cancelled` declaratively with `@OutboxPublish` from the order it returns.
5. The commit makes the order and its event visible together. A rollback - a constraint, a refused limit, an
   exception anywhere - takes both away.

Errors become RFC 9457 problem details in `OrderExceptionHandler`; their `type` URIs are listed in `ProblemTypes`.

### What the event carries

The payload is a record of `events-contract`, serialized to JSON by oncebox. Besides the order it carries the
correlation id of the request, the moment of the change and the W3C `traceparent` of the request, read by
`CurrentTraceParent` when the event is created. Kafka headers carry only what oncebox sets: `oncebox_event_id`
(a UUIDv7), `oncebox_event_type` and `oncebox_event_payload_type`. The
[events contract README](../events-contract/README.md) shows each event as it travels.

## The life of an outbox event

Everything after the commit is oncebox's: `@EnableOncebox` on `OnceboxConfiguration` starts one poller per event
type and the maintenance jobs, on a pool of `oncebox.thread-pool-size` threads.

```mermaid
stateDiagram-v2
    [*] --> PENDING: committed with the order
    PENDING --> IN_PROCESS: poller locks a batch
    IN_PROCESS --> PROCESSED: Kafka acknowledged
    IN_PROCESS --> PENDING: send failed, retries left (backoff)
    IN_PROCESS --> PENDING: stuck recovery, locked > 10 min
    IN_PROCESS --> FAILED: send failed, no retries left
    FAILED --> DLQ: moved to outbox_dlq_events (MOVED)
    PROCESSED --> [*]: clean-up after 24 h
```

- **Polling.** Each poller selects a batch of `PENDING` events of its type whose retry time has come, with
  `FOR UPDATE SKIP LOCKED`, and marks it `IN_PROCESS` in the same statement. Two instances of the service never
  pick the same row, and a slow instance does not block a fast one.
- **Per-type settings.** `order-created` is polled adaptively: the delay starts at 100 ms, every batch smaller
  than `batch-size` doubles it up to 5 s, and a full batch brings it back to 100 ms, so the latency stays low under
  load and the database quiet when idle.
  `order-cancelled` is polled on a fixed 1 s schedule. Batch size, retry count and backoff differ the same way;
  see `oncebox.outbox.events` in `application.yml`.
- **Sending.** The batch is sent with the `kafkaTemplate`; an acknowledged event becomes `PROCESSED`, a failed one
  goes back to `PENDING` with its next retry time, or to `FAILED` when its retries are used up. Sends of a batch that
  have not finished within the 90 s `emergency-timeout` count as failed.
- **Stuck recovery.** An event `IN_PROCESS` for longer than 10 minutes belonged to an instance that died mid-send;
  it is returned to `PENDING`. The Kafka producer timeouts (`max.block.ms`, `request.timeout.ms`,
  `delivery.timeout.ms`) are chosen so that a send always ends before both the emergency timeout and the stuck
  threshold; `OutboxTimeoutsUnitTest` holds these relations.
- **DLQ.** `FAILED` events are moved to `outbox_dlq_events`. The DLQ REST API under `/api/outbox-dlq/events`
  lists them, sends them back (`TO_RETRY`) or closes them (`RESOLVED`).
- **Clean-up.** `PROCESSED` events are deleted after 24 h, resolved DLQ events after 7 days. Each clean-up job
  takes a lock row in `oncebox_jobs` first, so with several instances only one runs it at a time; stuck recovery
  and the DLQ transfers lock the rows they work on with `FOR UPDATE SKIP LOCKED` instead.

## notification-service

```mermaid
flowchart LR
    K[(order-events)] --> CF[inbox listener<br/>container factory]
    CF --> L[OrderEventsListener]
    L --> IC["IdempotentConsumer<br/>@TransactionalConsumer"]
    IC --> I[(inbox_events)]
    IC --> NS[NotificationService]
    NS --> N[(notifications)]
    CF -. failed record .-> EH[DefaultErrorHandler] -.-> DLT[(order-events-dlt)]
```

- **Deserialization.** `inboxKafkaListenerContainerFactory` comes from oncebox. It reads the payload as a string
  and converts it to the class mapped to its `oncebox_event_type` under `oncebox.inbox.mappings`, so one listener
  takes both event types into the sealed `OrderEvent`.
- **Deduplication.** `OrderEventsListener` passes each message to the `@TransactionalConsumer` `IdempotentConsumer`.
  It opens a transaction, inserts the event id into `inbox_events` and, if the id was new, calls
  `NotificationService.notify(...)` in the same transaction. A known id ends the call without running the handler;
  a failed handler rolls back the id with the notification.
- **A second guard.** `notifications.event_id` is unique. If an id ever reached the handler twice - an inbox row
  cleaned up too early, say - the second insert is skipped instead of storing a second notification.
- **Inbox cache (optional).** With `INBOX_CACHE_ENABLED=true` the inbox first asks a Redis cache shared by every
  instance, `notification-service-inbox`, whether it has seen the id: a duplicate is then skipped without a database
  round trip. oncebox puts an id into the cache only after the inbox transaction has committed, and the cache keeps it
  for `INBOX_CACHE_TTL` (1 day by default), which the service refuses to start with if it is longer than the inbox
  TTL. The table stays the source of truth: an id the cache has forgotten is still found there. While Redis is away
  the handling fails as a transient failure and waits for it, like a database outage. Off by default, so the service
  needs no Redis.
- **Offsets.** Auto-commit is off; the container commits the offsets of a poll once its records are handled or
  parked on the dead letter topic.
- **Failures.** `KafkaErrorHandlingConfiguration` sorts them: a transient one (the database away) is retried with
  a backoff from 1 s to 30 s for as long as it lasts, holding the partition; a repeating one 3 times, 1 s apart; a
  record that can never succeed (`IllegalArgumentException`: an unknown type, a missing or malformed id, a payload
  that does not convert) goes to `order-events-dlt` at once.
- **Clean-up.** oncebox deletes inbox rows after 7 days, the longest a redelivery is expected to arrive.

The `ORDER_CREATED` and `ORDER_CANCELLED` notifications are written to the log (`channel` `LOG`) and stored; the
notifications API reads them by id or by order.

## Kafka

| Topic | Partitions | Written by | Read by |
|---|---|---|---|
| `order-events` | 3 | the order service's outbox, both event types | `notification-service` group |
| `order-events-dlt` | 1 | the notification service's error handler | nobody by default; inspect it with a console consumer |

The topics are created by the services on startup (`KafkaTopicConfiguration`, `KafkaErrorHandlingConfiguration`)
and, in the compose stacks, by an init container before the services start. The producer uses `acks=all` and
idempotence. oncebox sends without a key, so the events of one order may land on different partitions and arrive
in either order; the notification service treats each event on its own and never relies on their order.

## Data model

| Table | Database | Created by | Holds |
|---|---|---|---|
| `orders`, `order_items` | orders | Liquibase (`order-service/src/main/resources/db/changelog`) | orders and their lines |
| `outbox_events` | orders | oncebox on startup | events waiting, being sent or sent |
| `outbox_dlq_events` | orders | oncebox on startup | events that ran out of retries |
| `oncebox_jobs` | orders, notifications | oncebox on startup | locks of the clean-up jobs |
| `notifications` | notifications | Liquibase (`notification-service/src/main/resources/db/changelog`) | one row per handled event, `event_id` unique |
| `inbox_events` | notifications | oncebox on startup | ids of the events already handled |

The application tables are changed only by new Liquibase changesets; the oncebox tables follow the library's
version.

## Health and readiness

`/actuator/health` reports every component; readiness (`/actuator/health/readiness`) includes only what decides
whether the service should get HTTP traffic.

| Indicator | Service | In readiness | Reports |
|---|---|---|---|
| `db` | both | yes | the database answers |
| `kafka` | both | no | the broker answers within 3 s; orders are still accepted while it is away, the outbox keeps their events |
| `outbox` | `order-service` | no | `OUT_OF_SERVICE` when the oldest pending event has waited longer than 5 min since it was last touched, `DOWN` when an event has been `IN_PROCESS` longer than 135 s |

## Configuration

| Prefix | What | Where it is read |
|---|---|---|
| `app.*` | the services' own settings: topics, rate limits, bulkhead, health thresholds, consumer retries | `@ConfigurationProperties` records that check their values, by bean validation or in the constructor |
| `oncebox.*` | the outbox, the inbox, their pollers, retries, DLQ, clean-up and metrics | the oncebox starter |
| `spring.kafka.*` | producer and consumer settings | Spring Boot |
| `management.*` | actuator endpoints, metrics tags, tracing | Spring Boot |

Every value that differs between environments is an environment variable with a default in `application.yml`:
`DB_*`, `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_GROUP_ID`, `ORDER_EVENTS_*`, `ORDER_RATE_LIMIT_*`, `ORDER_BULKHEAD_*`,
`TRACING_SAMPLING_PROBABILITY`, `SERVER_PORT`, and for the inbox cache `INBOX_CACHE_ENABLED`, `INBOX_CACHE_TTL`,
`REDIS_HOST`, `REDIS_PORT`.

## Design decisions

- **Polling, not log-based CDC.** The outbox works on any database oncebox supports, needs nothing running besides
  the service, and keeps retries, backoff and the DLQ in SQL that can be read and queried. The price is up to one
  polling interval of latency, kept short by adaptive polling.
- **At-least-once, then effectively-once.** The producer side never tries to send exactly once; it sends until
  acknowledged. Duplicates are handled where they can be recognised - in the consumer, against the event id.
- **No ordering.** Events are independent facts about an order. A consumer that needs order would have to compare
  the moments carried in the payloads; none does today.
- **Plain JDBC.** Both services use `JdbcClient` with hand-written SQL. The order, its items and its outbox event
  are written on one connection in one transaction in the order the code says, with no persistence context
  flushing later, and the schema is small enough that a mapper would add more than it saves.
- **One topic for both events.** `order-created` and `order-cancelled` share `order-events`; the type header tells
  them apart. A new event type of the same aggregate needs a mapping, not a new topic and listener.
