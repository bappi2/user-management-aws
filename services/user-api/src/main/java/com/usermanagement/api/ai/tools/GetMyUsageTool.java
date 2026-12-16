package com.usermanagement.api.ai.tools;

import com.usermanagement.api.ai.AiTool;
import com.usermanagement.api.ai.Requirement;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.quotas.UsageView;
import com.usermanagement.api.users.User;
import java.util.LinkedHashMap;
import java.util.Map;

/** Demo tool (NONE): the user's metered features, same data as GET /me "usage" (no counting). */
public final class GetMyUsageTool implements AiTool {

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
                + "limit, remaining and resetAt (ISO-8601 UTC time when the limit resets; missing if unused).";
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
        Map<String, UsageView> usage = new LinkedHashMap<>();
        for (QuotaFeature feature : QuotaFeature.values()) {
            usage.put(feature.name(), UsageView.of(quotas.find(user, feature)));
        }
        return usage;
    }
}