package com.example.sqlopt;

import java.util.List;

/**
 * One slow-query case: the original ("slow") implementation and the optimized ("fast") one.
 * Both must return the same rows; only the execution strategy differs.
 */
public record QueryCase(String id, String title, String problem, String fix, Variant slow, Variant fast) {

    public Variant variant(String name) {
        return switch (name) {
            case "slow" -> slow;
            case "fast" -> fast;
            default -> throw new IllegalArgumentException("variant must be 'slow' or 'fast'");
        };
    }

    /**
     * @param sql              statement to run (for N+1 cases: the per-row statement)
     * @param params           bind parameters
     * @param sessionSettings  SET LOCAL statements applied first (used to reproduce "no index" plans)
     * @param nPlusOneParentSql when set, run this first and then {@code sql} once per returned id (the N+1 anti-pattern)
     */
    public record Variant(String sql, List<Object> params, List<String> sessionSettings, String nPlusOneParentSql) {

        public static Variant of(String sql, Object... params) {
            return new Variant(sql, List.of(params), List.of(), null);
        }

        public Variant withSettings(String... settings) {
            return new Variant(sql, params, List.of(settings), nPlusOneParentSql);
        }

        public static Variant nPlusOne(String parentSql, String perRowSql) {
            return new Variant(perRowSql, List.of(), List.of(), parentSql);
        }

        public boolean isNPlusOne() {
            return nPlusOneParentSql != null;
        }
    }
}
