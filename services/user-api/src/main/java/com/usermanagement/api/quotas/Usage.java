package com.usermanagement.api.quotas;

import java.time.Instant;

/**
 * One user's usage of one feature in the current window.
 * resetAt = when the window ends (all uses come back); null if the feature wasn't used in an open window.
 */
public record Usage(QuotaFeature feature, int used, int limit, Instant resetAt) {

    /** Uses left in this window; never negative (a lowered limit can leave used > limit). */
    public int remaining() {
        return Math.max(0, limit - used);
    }
}
