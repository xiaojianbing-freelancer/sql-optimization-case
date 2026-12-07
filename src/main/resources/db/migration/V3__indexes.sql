-- The fix. Each index is justified by a case in README.md.

-- Case 1 + 4: FK lookups and "latest orders of a customer" (also covers ORDER BY created_at DESC).
CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at DESC);

-- Case 2: range scans by date.
CREATE INDEX idx_orders_created_at ON orders (created_at);

-- Case 3: case-insensitive email login/lookup.
CREATE INDEX idx_customers_email_lower ON customers (lower(email));

ANALYZE customers;
ANALYZE orders;
