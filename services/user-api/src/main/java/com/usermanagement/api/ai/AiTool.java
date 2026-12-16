package com.usermanagement.api.ai;

import com.usermanagement.api.users.User;
import java.util.Map;

/**
 * One thing the assistant can look up (≈ Endpoint: one class per tool, registered in ToolRegistry).
 * Rules (6.2 design): the tool only reads the SIGNED-IN user's data ({@code user} comes from the token, never from
 * the model), the input schema never contains a userId, and the name never changes once released.
 */
public interface AiTool {

    /** snake_case, stable: the model, /v1/ai/capabilities and toolsUsed all use it. */
    String name();

    /** For the model: what it returns and when to use it. */
    String description();

    /** For the UI panel "What I can answer", e.g. "Your remaining questions". */
    String label();

    /** JSON Schema of the input, e.g. {"type":"object","properties":{}} for "no input". */
    Map<String, Object> inputSchema();

    Requirement requires();

    /** Runs the tool for the signed-in user. The result is serialized to JSON for the model. */
    Object run(User user, Map<String, Object> input);
}