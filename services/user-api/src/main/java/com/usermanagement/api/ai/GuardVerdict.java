package com.usermanagement.api.ai;

import java.util.List;

/**
 * Result of one ContentGuard check.
 *
 * @param blocked   the guard intervened (we only configure BLOCK actions, so intervened = blocked)
 * @param textUnits billed text units of this check, all policies together (1 unit = up to 1,000 characters
 *                  per policy): cost measurement, logged
 * @param filters   the filters that blocked, e.g. "PROMPT_ATTACK", "INSULTS" (log only; never the text)
 */
public record GuardVerdict(boolean blocked, int textUnits, List<String> filters) {

    public static final GuardVerdict PASSED = new GuardVerdict(false, 0, List.of());

    public GuardVerdict {
        filters = filters == null ? List.of() : List.copyOf(filters);
    }
}
