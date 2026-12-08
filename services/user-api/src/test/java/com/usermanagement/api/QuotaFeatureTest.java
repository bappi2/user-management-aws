package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Usage;
import com.usermanagement.api.users.Tier;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class QuotaFeatureTest {

    @Test
    void aiChatLimitsAndWindow() {
        assertEquals(3, QuotaFeature.AI_CHAT.limitFor(Tier.FREE));
        assertEquals(100, QuotaFeature.AI_CHAT.limitFor(Tier.PRO));
        assertEquals(Duration.ofDays(7), QuotaFeature.AI_CHAT.window());
    }

    /** Guard for the template: adding a feature or a tier without a limit fails here, not in production. */
    @Test
    void everyFeatureHasALimitForEveryTier() {
        for (QuotaFeature feature : QuotaFeature.values()) {
            for (Tier tier : Tier.values()) {
                assertTrue(feature.limitFor(tier) > 0, feature + " has no limit for " + tier);
            }
        }
    }

    /** A higher tier never gets fewer uses than a lower one (PRO includes FREE). */
    @Test
    void higherTierNeverGetsLess() {
        for (QuotaFeature feature : QuotaFeature.values()) {
            Tier[] tiers = Tier.values();
            for (int i = 1; i < tiers.length; i++) {
                assertTrue(feature.limitFor(tiers[i]) >= feature.limitFor(tiers[i - 1]),
                        feature + ": " + tiers[i] + " gets less than " + tiers[i - 1]);
            }
        }
    }

    @Test
    void remainingIsNeverNegative() {
        assertEquals(2, new Usage(QuotaFeature.AI_CHAT, 1, 3, null).remaining());
        assertEquals(0, new Usage(QuotaFeature.AI_CHAT, 3, 3, null).remaining());
        assertEquals(0, new Usage(QuotaFeature.AI_CHAT, 5, 3, null).remaining()); // limit lowered after use
    }
}
