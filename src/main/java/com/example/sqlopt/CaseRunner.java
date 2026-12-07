package com.example.sqlopt;

import com.example.sqlopt.QueryCase.Variant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Service
public class CaseRunner {

    public record RunResult(String caseId, String variant, double elapsedMs, int statements, List<Map<String, Object>> rows) {
    }

    public record BenchmarkRow(String caseId, String title, double slowMedianMs, double fastMedianMs, double speedup,
                               boolean sameResult) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final QueryCases cases;

    public CaseRunner(JdbcTemplate jdbc, TransactionTemplate tx, QueryCases cases) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.cases = cases;
    }

    /** Runs inside a read-only transaction so SET LOCAL settings never leak to other requests. */
    public RunResult run(String caseId, String variantName) {
        Variant v = cases.get(caseId).variant(variantName);
        return tx.execute(status -> {
            v.sessionSettings().forEach(jdbc::execute);
            long start = System.nanoTime();
            List<Map<String, Object>> rows;
            int statements;
            if (v.isNPlusOne()) {
                List<Long> ids = jdbc.queryForList(v.nPlusOneParentSql(), Long.class);
                rows = new ArrayList<>();
                for (Long id : ids) {
                    rows.addAll(jdbc.queryForList(v.sql(), id));
                }
                statements = ids.size() + 1;
            } else {
                rows = jdbc.queryForList(v.sql(), v.params().toArray());
                statements = 1;
            }
            double ms = (System.nanoTime() - start) / 1_000_000.0;
            return new RunResult(caseId, variantName, round(ms), statements, rows);
        });
    }

    /** EXPLAIN (ANALYZE, BUFFERS) of the variant; for N+1 it explains the per-row statement once. */
    public List<String> explain(String caseId, String variantName) {
        Variant v = cases.get(caseId).variant(variantName);
        return tx.execute(status -> {
            v.sessionSettings().forEach(jdbc::execute);
            Object[] params = v.isNPlusOne() ? new Object[]{1L} : v.params().toArray();
            return jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS, COSTS OFF) " + v.sql(), String.class, params);
        });
    }

    public List<BenchmarkRow> benchmark(int runs) {
        List<BenchmarkRow> result = new ArrayList<>();
        for (QueryCase c : cases.all()) {
            RunResult slowWarm = run(c.id(), "slow"); // warm cache so both sides are measured fairly
            RunResult fastWarm = run(c.id(), "fast");
            double slow = median(c.id(), "slow", runs);
            double fast = median(c.id(), "fast", runs);
            result.add(new BenchmarkRow(c.id(), c.title(), slow, fast, round(slow / Math.max(fast, 0.001)),
                    slowWarm.rows().equals(fastWarm.rows())));
        }
        return result;
    }

    private double median(String caseId, String variant, int runs) {
        double[] t = new double[runs];
        for (int i = 0; i < runs; i++) {
            t[i] = run(caseId, variant).elapsedMs();
        }
        Arrays.sort(t);
        return t[runs / 2];
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
