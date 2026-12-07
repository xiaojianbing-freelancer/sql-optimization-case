-- Deterministic synthetic data. Sizes come from Flyway placeholders (see application.yml).
SELECT setseed(0.42);

INSERT INTO customers (email, full_name, country, created_at)
SELECT
    -- Mixed case on purpose: real-world emails are not normalised.
    CASE WHEN g % 3 = 0 THEN 'User' || g || '@Example.com' ELSE 'user' || g || '@example.com' END,
    'Customer ' || g,
    (ARRAY ['US','GB','DE','FR','CA','AU','IN','BR','JP','CN'])[1 + (g % 10)],
    TIMESTAMP '2023-01-01' + (random() * 365) * INTERVAL '1 day'
FROM generate_series(1, ${customers}) AS g;

INSERT INTO orders (customer_id, status, total_cents, created_at)
SELECT
    -- Skewed: a small share of customers place most orders, like real shops.
    1 + floor(power(random(), 2) * ${customers})::bigint,
    (ARRAY ['NEW','PAID','PAID','PAID','SHIPPED','SHIPPED','SHIPPED','CANCELLED'])[1 + floor(random() * 8)::int],
    500 + floor(random() * 50000)::bigint,
    TIMESTAMP '2025-01-01' + (random() * 700) * INTERVAL '1 day'
FROM generate_series(1, ${orders}) AS g;

ANALYZE customers;
ANALYZE orders;
