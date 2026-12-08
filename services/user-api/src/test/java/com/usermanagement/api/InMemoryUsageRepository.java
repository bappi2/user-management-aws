package com.usermanagement.api;

import com.usermanagement.api.quotas.ConsumeResult;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Usage;
import com.usermanagement.api.quotas.UsageRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/** Same rules as DynamoDbUsageRepository (AP7–AP9), in a map. For unit tests only. */
class InMemoryUsageRepository implements UsageRepository {

    private record Entry(int used, Instant windowStart) {}

    private final Map<String, Entry> entries = new HashMap<>();

    @Override
    public ConsumeResult consume(String userId, QuotaFeature feature, int limit, Instant now) {
        if (limit < 1) {
            return new ConsumeResult(false, new Usage(feature, 0, limit, null));
        }
        Entry entry = openEntry(userId, feature, now);
        if (entry == null) {
            entries.put(key(userId, feature), new Entry(1, now));
            return new ConsumeResult(true, new Usage(feature, 1, limit, now.plus(feature.window())));
        }
        Instant resetAt = entry.windowStart().plus(feature.window());
        if (entry.used() >= limit) {
            return new ConsumeResult(false, new Usage(feature, entry.used(), limit, resetAt));
        }
        entries.put(key(userId, feature), new Entry(entry.used() + 1, entry.windowStart()));
        return new ConsumeResult(true, new Usage(feature, entry.used() + 1, limit, resetAt));
    }

    @Override
    public boolean refund(String userId, QuotaFeature feature, Instant resetAt) {
        Entry entry = entries.get(key(userId, feature));
        if (entry == null || entry.used() < 1 || !entry.windowStart().plus(feature.window()).equals(resetAt)) {
            return false;
        }
        entries.put(key(userId, feature), new Entry(entry.used() - 1, entry.windowStart()));
        return true;
    }

    @Override
    public Usage find(String userId, QuotaFeature feature, int limit, Instant now) {
        Entry entry = openEntry(userId, feature, now);
        return entry == null
                ? new Usage(feature, 0, limit, null)
                : new Usage(feature, entry.used(), limit, entry.windowStart().plus(feature.window()));
    }

    /** The entry if its window is still open at {@code now}, else null. */
    private Entry openEntry(String userId, QuotaFeature feature, Instant now) {
        Entry entry = entries.get(key(userId, feature));
        if (entry == null || !entry.windowStart().plus(feature.window()).isAfter(now)) {
            return null;
        }
        return entry;
    }

    private static String key(String userId, QuotaFeature feature) {
        return userId + "|" + feature;
    }
}
