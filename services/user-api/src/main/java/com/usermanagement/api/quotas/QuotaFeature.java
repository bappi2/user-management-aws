package com.usermanagement.api.quotas;

import com.usermanagement.api.users.Tier;
import java.time.Duration;
import java.util.Map;

/**
 * Metered features: how long a window lasts and how many uses each tier gets per window.
 * Limits live here (not in DynamoDB), so changing one needs no migration and applies on the next request.
 * Stored on USER#<sub>/USAGE#<name()>.
 */
public enum QuotaFeature {
    AI_CHAT(Duration.ofDays(7), Map.of(Tier.FREE, 3, Tier.PRO, 100));

    private final Duration window;
    private final Map<Tier, Integer> limits;

    QuotaFeature(Duration window, Map<Tier, Integer> limits) {
        this.window = window;
        this.limits = Map.copyOf(limits);
    }

    /** How long a window lasts, counted from the first use in it. */
    public Duration window() {
        return window;
    }

    /** Uses per window for this tier. A tier without an entry gets 0: when unsure, grant the least. */
    public int limitFor(Tier tier) {
        return limits.getOrDefault(tier, 0);
    }
}
