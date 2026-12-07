# PostgreSQL Slow-Query Case Study (Spring Boot)

Five slow queries that show up again and again in real Spring/JPA codebases, each with the original SQL,
the fix, **`EXPLAIN ANALYZE` before and after**, and a live benchmark on **2,000,000 orders / 200,000 customers**.
Every fix is covered by a test that proves the result is unchanged **and** the new plan really uses the index.

![Java 17+](https://img.shields.io/badge/Java-17%2B-blue) ![Spring Boot 3.5](https://img.shields.io/badge/Spring%20Boot-3.5-green) ![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-336791)

## Results

Measured with `scripts/benchmark.sh 7` (median of 7 runs, warm cache, PostgreSQL 16 in Docker on a laptop-class VM):

| # | Case | Before | After | Speed-up |
|---|---|---:|---:|---:|
| 1 | Customer's latest orders: FK without an index | 41.2 ms | 0.45 ms | **~90x** |
| 2 | Daily revenue: `date_trunc()` on an indexed column | 76.9 ms | 3.5 ms | **~22x** |
| 3 | Login by email: `ILIKE` instead of an expression index | 77.8 ms | 0.27 ms | **~290x** |
| 4 | Customer list with stats: N+1 queries (51 → 1 statement) | 41.2 ms | 30.5 ms | 1.4x locally* |
| 5 | Admin list page 75,001: `OFFSET` pagination | 111.9 ms | 0.39 ms | **~290x** |

\* Case 4 runs against a database on the same machine, where a round trip costs ~0.1 ms. Against a managed
database (RDS, Cloud SQL) a round trip is typically 0.5–2 ms, so the 50 extra statements alone add 25–100 ms
per page, and they also hold a pooled connection 51 times longer. The fix removes them entirely.

Numbers are per query. Under concurrent load the "before" versions are worse than the table suggests: they
read the whole table, so they compete for CPU and I/O with everything else.

## The cases

### 1. Foreign key without an index

PostgreSQL does **not** create an index for a `FOREIGN KEY`. The "my orders" page scans 2M rows:

```sql
SELECT id, status, total_cents, created_at FROM orders
WHERE customer_id = ? ORDER BY created_at DESC LIMIT 10;
```

```
Before:  ->  Sort  (Sort Key: created_at DESC)
               ->  Parallel Seq Scan on orders   Rows Removed by Filter: 666656 (x3 workers)
         Execution Time: 34.9 ms
```

Fix: one composite index serves the filter **and** the sort, so the database reads exactly 10 index entries:

```sql
CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at DESC);
```

```
After:   Limit -> Index Scan using idx_orders_customer_created on orders (rows=10)
         Execution Time: 0.57 ms
```

### 2. Function on an indexed column (non-sargable predicate)

```sql
-- Before: the index on created_at cannot be used
SELECT count(*), sum(total_cents) FROM orders WHERE date_trunc('day', created_at) = '2026-03-15';
```
```
Parallel Seq Scan on orders  Rows Removed by Filter: 665728 (x3)   Execution Time: 69.2 ms
```

```sql
-- After: half-open range on the raw column
SELECT count(*), sum(total_cents) FROM orders
WHERE created_at >= '2026-03-15' AND created_at < '2026-03-16';
```
```
Bitmap Index Scan on idx_orders_created_at (rows=2815) -> Bitmap Heap Scan   Execution Time: 7.95 ms
```

The same applies to `WHERE YEAR(created_at) = 2026`, `CAST(col AS DATE)`, `col + 1 = ?`, `COALESCE(col, ...) = ?`.

### 3. Case-insensitive lookup

```sql
-- Before
SELECT id, email, full_name FROM customers WHERE email ILIKE 'user12345@example.com';
```
```
Seq Scan on customers  Rows Removed by Filter: 199999   Execution Time: 124.9 ms
```

```sql
-- After
CREATE INDEX idx_customers_email_lower ON customers (lower(email));
SELECT id, email, full_name FROM customers WHERE lower(email) = lower(?);
```
```
Index Scan using idx_customers_email_lower on customers (rows=1)   Execution Time: 0.08 ms
```

### 4. N+1 queries

Typical with JPA lazy associations: load 50 customers, then touch `customer.getOrders()` for each.

```
Before:  SELECT id FROM customers ORDER BY id LIMIT 50;                       -- 1
         SELECT ... FROM customers c LEFT JOIN orders o ... WHERE c.id = ?;   -- x50
After:   SELECT c.id, c.full_name, count(o.id), sum(o.total_cents)
         FROM (SELECT ... FROM customers ORDER BY id LIMIT 50) c
         LEFT JOIN orders o ON o.customer_id = c.id GROUP BY c.id, c.full_name;   -- 1
```

In JPA the equivalents are a DTO projection query, `JOIN FETCH`, `@EntityGraph`, or `hibernate.default_batch_fetch_size`.

### 5. Deep OFFSET pagination

```sql
-- Before: page 75,001
SELECT ... FROM orders ORDER BY id DESC OFFSET 1500000 LIMIT 20;
```
```
Index Scan Backward using orders_pkey on orders (rows=1500020)   Execution Time: 257.6 ms
```

```sql
-- After: keyset / seek pagination. The client sends the last id it saw.
SELECT ... FROM orders WHERE id < :lastSeenId ORDER BY id DESC LIMIT 20;
```
```
Index Scan Backward using orders_pkey on orders (rows=20)   Execution Time: 0.11 ms
```

Cost no longer grows with the page number. (In the demo the "last seen id" is derived so both versions return
the same page and can be compared.)

## Run it

```bash
docker compose up --build          # first start seeds 2M orders, about 35 s
scripts/benchmark.sh               # prints the table above for your machine
```

Quick look with less data: `SEED_ORDERS=200000 SEED_CUSTOMERS=20000 docker compose up --build`.

### API

| Method | Path | |
|---|---|---|
| `GET` | `/api/cases` | All cases: problem, fix, SQL of both variants |
| `GET` | `/api/cases/{id}/{slow\|fast}` | Run once: rows, elapsed ms, number of statements |
| `GET` | `/api/cases/{id}/{slow\|fast}/explain` | `EXPLAIN (ANALYZE, BUFFERS)` as plain text |
| `GET` | `/api/benchmark?runs=7` | Median timings, speed-up, and a check that both variants return the same rows |

```bash
curl -s localhost:8080/api/cases/3-case-insensitive-lookup/slow/explain
```

You can also connect with `psql -h localhost -U shop shop` (password `shop`) and run the SQL by hand.

## How "before" is reproduced

All indexes from `V3__indexes.sql` exist, so the "before" versions are the original queries that **cannot** use
them (cases 2–5). For case 1 the "before" plan is reproduced with `SET LOCAL enable_indexscan = off` /
`enable_bitmapscan = off` inside a read-only transaction, which gives the planner the same choices it had
before the index existed (verified against a database without the index: 38.8 ms, same plan).

## Tests

```bash
./mvnw test      # needs Docker: Testcontainers starts PostgreSQL 16 and seeds 200k orders
```

11 tests:

- for every case, the optimized query returns **exactly the same rows** as the original
- the "before" plans contain a `Seq Scan`; the "after" plans use the intended index
  (`idx_orders_customer_created`, `idx_orders_created_at`, `idx_customers_email_lower`) and, for case 1, no sort
- N+1 is 51 statements before and 1 after
- keyset pagination reads 20 rows instead of offset + 20
- `SET LOCAL` used to reproduce the old plan does not leak into other queries

## Project layout

```
src/main/resources/db/migration
├── V1__schema.sql     Schema with primary keys only (the "inherited" state)
├── V2__seed.sql       Deterministic synthetic data via generate_series (sizes are placeholders)
└── V3__indexes.sql    The fix: three indexes, each justified by a case
src/main/java/com/example/sqlopt
├── QueryCases.java    The five cases: problem, fix, slow SQL, fast SQL
├── CaseRunner.java    Runs / explains / benchmarks a variant in a read-only transaction
└── CaseController.java
scripts/benchmark.sh   Markdown results table
```

## How I approach a slow-query job

1. Find the real offenders: `pg_stat_statements` (total time, calls, mean), slow query log, APM traces.
2. `EXPLAIN (ANALYZE, BUFFERS)` on production-like data, not on an empty dev database.
3. Fix the query shape first (sargable predicates, no N+1, keyset pagination), then add the **fewest** indexes
   that serve it; every index slows writes and uses memory.
4. Prove it: same results, new plan, before/after numbers, and build indexes with `CREATE INDEX CONCURRENTLY`
   on live tables.
