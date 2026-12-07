package com.example.sqlopt;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs against real PostgreSQL 16 with 200k seeded orders. Guards the two things that matter for an
 * optimization: the result is unchanged, and the new plan really uses the index.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class QueryCasesIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired CaseRunner runner;
    @Autowired QueryCases cases;

    @ParameterizedTest
    @ValueSource(strings = {"1-missing-fk-index", "2-non-sargable-date", "3-case-insensitive-lookup",
            "4-n-plus-one", "5-deep-offset-pagination"})
    void optimizedQueryReturnsExactlyTheSameRows(String caseId) {
        var slow = runner.run(caseId, "slow");
        var fast = runner.run(caseId, "fast");
        assertThat(fast.rows()).isNotEmpty().isEqualTo(slow.rows());
    }

    @Test
    void missingIndexPlanScansTableButFixedPlanUsesCompositeIndex() {
        assertThat(plan("1-missing-fk-index", "slow")).contains("Seq Scan on orders");
        assertThat(plan("1-missing-fk-index", "fast")).contains("idx_orders_customer_created")
                .doesNotContain("Seq Scan").doesNotContain("Sort Method"); // index order satisfies ORDER BY
    }

    @Test
    void sargableDateRangeUsesCreatedAtIndex() {
        assertThat(plan("2-non-sargable-date", "slow")).contains("Seq Scan on orders");
        assertThat(plan("2-non-sargable-date", "fast")).contains("idx_orders_created_at").doesNotContain("Seq Scan");
    }

    @Test
    void emailLookupUsesExpressionIndex() {
        assertThat(plan("3-case-insensitive-lookup", "slow")).contains("Seq Scan on customers");
        assertThat(plan("3-case-insensitive-lookup", "fast")).contains("idx_customers_email_lower");
    }

    @Test
    void nPlusOneBecomesOneStatement() {
        assertThat(runner.run("4-n-plus-one", "slow").statements()).isEqualTo(51);
        assertThat(runner.run("4-n-plus-one", "fast").statements()).isEqualTo(1);
    }

    @Test
    void keysetPaginationReadsOnlyThePageNotTheOffset() {
        // Rows actually produced by the index scan: the whole offset vs. just the page.
        assertThat(plan("5-deep-offset-pagination", "slow")).contains("rows=150020 loops=1");
        assertThat(plan("5-deep-offset-pagination", "fast")).containsPattern("Index Scan Backward using orders_pkey on orders \\(actual time=[0-9.]+ rows=20 ");
    }

    @Test
    void sessionSettingsDoNotLeakToOtherQueries() {
        runner.run("1-missing-fk-index", "slow"); // uses SET LOCAL enable_indexscan = off
        assertThat(plan("1-missing-fk-index", "fast")).contains("idx_orders_customer_created");
    }

    private String plan(String caseId, String variant) {
        return String.join("\n", runner.explain(caseId, variant));
    }
}
