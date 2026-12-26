--liquibase formatted sql

--changeset order-service-debezium:002-outbox
CREATE TABLE outbox (
    id           UUID         PRIMARY KEY,
    aggregatetype VARCHAR(255) NOT NULL,
    aggregateid  VARCHAR(255) NOT NULL,
    type         VARCHAR(255) NOT NULL,
    payload      JSONB         NOT NULL
);

CREATE INDEX outbox_aggregateid_idx ON outbox (aggregateid);
