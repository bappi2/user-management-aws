package com.usermanagement.api.quotas;

import java.time.Instant;

/** Usage counters per user and feature (USER#<sub>/USAGE#<feature>). See docs/dynamodb.md AP7–AP9. */
public interface UsageRepository {

    /** AP7: counts one use if the window is open and used < limit; starts a new window if there is none (or it expired). */
    ConsumeResult consume(String userId, QuotaFeature feature, int limit, Instant now);

    /**
     * AP8: gives one use back, but only in the window that ends at {@code resetAt} (a newer window is left alone).
     * @return false if there was nothing to give back (already 0, or a new window started)
     */
    boolean refund(String userId, QuotaFeature feature, Instant resetAt);

    /** AP9: current usage; a missing or expired window reads as used 0, resetAt null. */
    Usage find(String userId, QuotaFeature feature, int limit, Instant now);
}
