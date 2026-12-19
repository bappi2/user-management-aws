package com.usermanagement.api.ai.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.usermanagement.api.ai.AiTool;
import com.usermanagement.api.ai.Requirement;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.quotas.Usage;
import com.usermanagement.api.users.User;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Demo tool (NONE): the user's metered features, same numbers as GET /me "usage" (no counting) plus the window
 * length. Without windowDays the model can't answer "how many per week?" (model comparison, Dec 18).
 */
public final class GetMyUsageTool implements AiTool {

    /** Tool output only (not UsageView: the /me and chat contracts stay unchanged). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FeatureUsage(int used, int limit, int remaining, String resetAt, long windowDays) {

        static FeatureUsage of(Usage usage) {
            return new FeatureUsage(usage.used(), usage.limit(), usage.remaining(),
                    usage.resetAt() == null ? null : usage.resetAt().toString(), usage.feature().window().toDays());
        }
    }

    private final Quotas quotas;

    public GetMyUsageTool(Quotas quotas) {
        this.quotas = quotas;
    }

    @Override
    public String name() {
        return "get_my_usage";
    }

    @Override
    public String description() {
        return "Returns the signed-in user's usage of metered features, e.g. AI_CHAT (assistant questions): used, "
                + "limit (uses allowed per window on the user's plan), remaining, windowDays (window length in days; "
                + "a window starts at the first use) and resetAt (ISO-8601 UTC time when the window ends; missing "
                + "if unused).";
    }

    @Override
    public String label() {
        return "Your remaining questions";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return Map.of("type", "object", "properties", Map.of());
    }

    @Override
    public Requirement requires() {
        return Requirement.none();
    }

    @Override
    public Object run(User user, Map<String, Object> input) {
        Map<String, FeatureUsage> usage = new LinkedHashMap<>();
        for (QuotaFeature feature : QuotaFeature.values()) {
            usage.put(feature.name(), FeatureUsage.of(quotas.find(user, feature)));
        }
        return usage;
    }
}