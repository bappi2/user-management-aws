package com.usermanagement.api.ai;

import java.util.List;

/**
 * What the ContentGuard did for one question (log only: the 6.2f beta measurement of cost, latency and
 * false positives).
 *
 * @param enabled   false = stage without a guardrail (nothing below is meaningful)
 * @param checks    how many checks ran (2 normally, 1 when the question was blocked)
 * @param textUnits billed text units of all checks together
 * @param blockedBy INPUT or OUTPUT when a check blocked, else null
 * @param filters   the filters that blocked (empty when nothing was blocked)
 * @param latencyMs time spent in the checks
 */
public record GuardReport(boolean enabled, int checks, int textUnits, ContentGuard.Source blockedBy,
                          List<String> filters, long latencyMs) {

    /** Placeholder until ChatService has run the output check. */
    static final GuardReport NOT_RUN = new GuardReport(false, 0, 0, null, List.of(), 0);

    public GuardReport {
        filters = filters == null ? List.of() : List.copyOf(filters);
    }
}
