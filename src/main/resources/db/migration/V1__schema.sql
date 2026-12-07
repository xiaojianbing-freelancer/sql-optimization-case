-- Typical schema as found in many inherited projects: primary keys only.
-- Note: PostgreSQL does NOT create an index for a FOREIGN KEY automatically.
CREATE TABLE customers (
    id         BIGSERIAL PRIMARY KEY,
    email      VARCHAR(255) NOT NULL,
    full_name  VARCHAR(255) NOT NULL,
    country    CHAR(2)      NOT NULL,
    created_at TIMESTAMP    NOT NULL
);

CREATE TABLE orders (
    id          BIGSERIAL PRIMARY KEY,
    customer_id BIGINT      NOT NULL REFERENCES customers (id),
    status      VARCHAR(16) NOT NULL,
    total_cents BIGINT      NOT NULL,
    created_at  TIMESTAMP   NOT NULL
);
