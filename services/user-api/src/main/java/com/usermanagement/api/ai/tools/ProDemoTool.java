package com.usermanagement.api.ai.tools;

import com.usermanagement.api.ai.AiTool;
import com.usermanagement.api.ai.Requirement;
import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;
import java.util.Map;

/**
 * Demo tool (PRO only), like GET /v1/demo/pro: proves the "not allowed" path from day one. A new project replaces it
 * with its first real PRO tool.
 */
public final class ProDemoTool implements AiTool {

    public record Result(String insight) {}

    @Override
    public String name() {
        return "get_pro_insight";
    }

    @Override
    public String description() {
        return "PRO plan only. Returns a demo insight for PRO users (template placeholder for a real PRO feature).";
    }

    @Override
    public String label() {
        return "PRO insight (demo)";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return Map.of("type", "object", "properties", Map.of());
    }

    @Override
    public Requirement requires() {
        return Requirement.tier(Tier.PRO);
    }

    @Override
    public Object run(User user, Map<String, Object> input) {
        return new Result("PRO demo insight for " + user.firstName() + ": replace this tool with a real PRO feature.");
    }
}