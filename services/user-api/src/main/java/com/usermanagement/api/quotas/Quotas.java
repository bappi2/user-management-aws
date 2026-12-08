package com.usermanagement.api.quotas;

import com.usermanagement.api.http.ApiException;
import com.usermanagement.api.users.User;
import java.time.Clock;

/**
 * The one place endpoints use for metered features (like TierCheck for tiers): the limit comes from the user's tier,
 * the counting from UsageRepository. Count BEFORE the expensive work; refund if that work fails.
 */
public final class Quotas {

    private final UsageRepository usages;
    private final Clock clock;

    public Quotas(UsageRepository usages, Clock clock) {
        this.usages = usages;
        this.clock = clock;
    }

    /** Counts one use, or throws 429 Quota.Exceeded (with resetAt). @return the usage after counting */
    public Usage consume(User user, QuotaFeature feature) {
        ConsumeResult result = usages.consume(user.id(), feature, feature.limitFor(user.tier()), clock.instant());
        if (!result.allowed()) {
            throw ApiException.quotaExceeded(result.usage().resetAt());
        }
        return result.usage();
    }

    /** Gives back the use counted by {@link #consume} (call it when the expensive work failed). */
    public boolean refund(User user, Usage consumed) {
        return usages.refund(user.id(), consumed.feature(), consumed.resetAt());
    }

    /** Current usage for /me (no counting). */
    public Usage find(User user, QuotaFeature feature) {
        return usages.find(user.id(), feature, feature.limitFor(user.tier()), clock.instant());
    }
}
