package com.usermanagement.api.ai.tools;

import com.usermanagement.api.ai.AiTool;
import com.usermanagement.api.ai.Requirement;
import com.usermanagement.api.users.User;
import java.util.Map;

/** Demo tool (NONE): the signed-in user's own profile. Needs no repository: the chat already loaded the user. */
public final class GetMyProfileTool implements AiTool {

    public record Result(String firstName, String lastName, String email, String plan) {}

    @Override
    public String name() {
        return "get_my_profile";
    }

    @Override
    public String description() {
        return "Returns the signed-in user's own profile: first name, last name, email and plan (FREE or PRO).";
    }

    @Override
    public String label() {
        return "Your profile and plan";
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
        return new Result(user.firstName(), user.lastName(), user.email(), user.tier().name());
    }
}