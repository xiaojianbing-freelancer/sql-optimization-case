package com.example.sqlopt;

import com.example.sqlopt.QueryCase.Variant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** The catalogue of cases. Each one is a pattern regularly found in real codebases. */
@Component
public class QueryCases {

    private final Map<String, QueryCase> cases = new LinkedHashMap<>();

    public QueryCases(@Value("${cases.pagination-offset:1500000}") int paginationOffset) {
        String latestOrders = """
                SELECT id, status, total_cents, created_at
                FROM orders
                WHERE customer_id = ?
                ORDER BY created_at DESC
                LIMIT 10""";
        add(new QueryCase("1-missing-fk-index",
                "Customer's latest orders: foreign key without an index",
                "PostgreSQL does not index foreign keys automatically. Every 'my orders' page scans all orders.",
                "Composite index (customer_id, created_at DESC) serves both the filter and the ORDER BY ... LIMIT.",
                // "slow" reproduces the plan the database had before the index existed.
                // The comment makes it a distinct statement, so the JDBC driver's cached plan for the fast
                // variant (same SQL text otherwise) is never reused here.
                Variant.of("/* before index */ " + latestOrders, 4242L).withSettings("SET LOCAL enable_indexscan = off",
                        "SET LOCAL enable_bitmapscan = off"),
                Variant.of(latestOrders, 4242L)));

        LocalDate day = LocalDate.of(2026, 3, 15);
        add(new QueryCase("2-non-sargable-date",
                "Daily revenue: function applied to an indexed column",
                "date_trunc('day', created_at) = ? hides the column from the index, so the whole table is read.",
                "Rewrite as a half-open range on the raw column: created_at >= day AND created_at < day + 1.",
                Variant.of("""
                        SELECT count(*) AS orders, sum(total_cents) AS revenue_cents
                        FROM orders
                        WHERE date_trunc('day', created_at) = ?::timestamp""", day),
                Variant.of("""
                        SELECT count(*) AS orders, sum(total_cents) AS revenue_cents
                        FROM orders
                        WHERE created_at >= ?::timestamp AND created_at < ?::timestamp""", day, day.plusDays(1))));

        // Stored as "User12345@Example.com"; the user types it in lower case.
        String email = "user12345@example.com";
        add(new QueryCase("3-case-insensitive-lookup",
                "Login by email: ILIKE instead of an expression index",
                "email ILIKE ? cannot use a B-tree index, so each login scans every customer.",
                "Expression index on lower(email) and the matching predicate lower(email) = lower(?).",
                Variant.of("SELECT id, email, full_name FROM customers WHERE email ILIKE ?", email),
                Variant.of("SELECT id, email, full_name FROM customers WHERE lower(email) = lower(?)", email)));

        add(new QueryCase("4-n-plus-one",
                "Customer list with order stats: N+1 queries",
                "The list query is followed by one stats query per customer (typical ORM lazy loading): 51 round trips.",
                "One query: aggregate orders per customer and join, so the database does the work in a single pass.",
                Variant.nPlusOne(
                        "SELECT id FROM customers ORDER BY id LIMIT 50",
                        """
                        SELECT c.id, c.full_name, count(o.id) AS orders, coalesce(sum(o.total_cents), 0) AS spent_cents
                        FROM customers c LEFT JOIN orders o ON o.customer_id = c.id
                        WHERE c.id = ?
                        GROUP BY c.id, c.full_name"""),
                Variant.of("""
                        SELECT c.id, c.full_name, count(o.id) AS orders, coalesce(sum(o.total_cents), 0) AS spent_cents
                        FROM (SELECT id, full_name FROM customers ORDER BY id LIMIT 50) c
                        LEFT JOIN orders o ON o.customer_id = c.id
                        GROUP BY c.id, c.full_name
                        ORDER BY c.id""")));

        add(new QueryCase("5-deep-offset-pagination",
                "Admin order list, page 75,001: OFFSET pagination",
                "OFFSET 1,500,000 makes the database read and throw away 1.5M rows to return 20.",
                "Keyset (seek) pagination: remember the last id of the previous page and continue from there.",
                Variant.of("""
                        SELECT id, customer_id, total_cents, created_at
                        FROM orders
                        ORDER BY id DESC
                        OFFSET ? LIMIT 20""", paginationOffset),
                Variant.of("""
                        SELECT id, customer_id, total_cents, created_at
                        FROM orders
                        WHERE id < (SELECT max(id) FROM orders) - ? + 1
                        ORDER BY id DESC
                        LIMIT 20""", paginationOffset)));
    }

    private void add(QueryCase c) {
        cases.put(c.id(), c);
    }

    public List<QueryCase> all() {
        return List.copyOf(cases.values());
    }

    public QueryCase get(String id) {
        QueryCase c = cases.get(id);
        if (c == null) {
            throw new NoSuchElementException("Unknown case " + id + ". Known: " + cases.keySet());
        }
        return c;
    }
}
