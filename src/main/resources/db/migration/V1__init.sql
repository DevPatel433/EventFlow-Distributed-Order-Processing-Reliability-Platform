create table orders (
    id              uuid primary key,
    customer_id     varchar(64)   not null,
    idempotency_key varchar(128)  not null,
    request_hash    varchar(64)   not null,
    status          varchar(32)   not null,
    total_amount    numeric(12,2) not null,
    failure_reason  varchar(255),
    correlation_id  varchar(64),
    version         bigint        not null,
    created_at      timestamptz   not null,
    updated_at      timestamptz   not null,
    -- Duplicate-submission guard: the database, not application code, is the arbiter.
    constraint uq_orders_customer_idempotency unique (customer_id, idempotency_key)
);
create index idx_orders_status_updated on orders (status, updated_at);
create index idx_orders_customer_created on orders (customer_id, created_at desc);

create table order_items (
    id         bigserial primary key,
    order_id   uuid          not null references orders (id),
    sku        varchar(64)   not null,
    quantity   integer       not null check (quantity > 0),
    unit_price numeric(12,2) not null
);
create index idx_order_items_order on order_items (order_id);

create table inventory (
    sku        varchar(64) primary key,
    available  integer       not null check (available >= 0),   -- last line of defence against overselling
    reserved   integer       not null check (reserved  >= 0),
    unit_price numeric(12,2) not null check (unit_price > 0),
    version    bigint        not null
);

create table inventory_reservations (
    id         bigserial primary key,
    order_id   uuid        not null,
    sku        varchar(64) not null,
    quantity   integer     not null check (quantity > 0),
    status     varchar(16) not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint uq_reservation_order_sku unique (order_id, sku)
);

create table payments (
    id         bigserial primary key,
    order_id   uuid          not null unique,   -- at most one charge per order
    amount     numeric(12,2) not null,
    status     varchar(16)   not null,
    reason     varchar(255),
    created_at timestamptz   not null
);

-- Transactional outbox: written in the same transaction as the state change it describes.
create table outbox_events (
    id             uuid primary key,
    aggregate_id   uuid         not null,
    event_type     varchar(64)  not null,
    destination    varchar(32)  not null,
    payload        text         not null,
    correlation_id varchar(64),
    created_at     timestamptz  not null,
    published_at   timestamptz,
    attempts       integer      not null default 0
);
create index idx_outbox_unpublished on outbox_events (created_at) where published_at is null;

-- Consumer-side idempotency: (consumer, event_id) can be recorded once.
create table processed_events (
    consumer     varchar(64) not null,
    event_id     uuid        not null,
    processed_at timestamptz not null,
    primary key (consumer, event_id)
);

create table notifications (
    id         bigserial primary key,
    order_id   uuid         not null,
    event_type varchar(64)  not null,
    message    varchar(255) not null,
    created_at timestamptz  not null
);
