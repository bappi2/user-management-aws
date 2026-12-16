package com.usermanagement.api.ai;

import com.usermanagement.api.http.Json;
import com.usermanagement.api.users.User;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * All tools of the assistant (≈ the endpoint list in ApiHandler). One source for both the model's tool list and
 * /v1/ai/capabilities, so they can't drift apart. {@link #run} NEVER throws: every problem becomes an error result
 * the model can explain ("needs PRO", "try again later"), so one bad tool call can't break the chat.
 */
public final class ToolRegistry {

    /** Bedrock allows [a-zA-Z0-9_-]{1,64}; we use snake_case. */
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    private final Map<String, AiTool> tools = new LinkedHashMap<>();
    private final int maxOutputBytes;

    public ToolRegistry(List<AiTool> tools, int maxOutputBytes) {
        for (AiTool tool : tools) {
            if (!NAME.matcher(tool.name()).matches()) {
                throw new IllegalArgumentException("Tool name must be snake_case (max 64): " + tool.name());
            }
            if (this.tools.putIfAbsent(tool.name(), tool) != null) {
                throw new IllegalArgumentException("Duplicate tool name: " + tool.name());
            }
        }
        this.maxOutputBytes = maxOutputBytes;
    }

    /** Every tool, in registration order (also the locked ones: the model should be able to say "needs PRO"). */
    public List<AiTool> tools() {
        return List.copyOf(tools.values());
    }

    /** The tool list for the model. */
    public List<AiToolSpec> specs() {
        return tools.values().stream()
                .map(tool -> new AiToolSpec(tool.name(), tool.description(), tool.inputSchema()))
                .toList();
    }

    /** Runs one tool call for the signed-in user. Never throws. */
    public ToolOutcome run(User user, AiContent.ToolCall call) {
        AiTool tool = tools.get(call.name());
        if (tool == null) {
            return error(call, "Tool.Unknown", Map.of("message", "There is no tool named " + call.name() + "."), null);
        }
        Requirement requirement = tool.requires();
        if (!requirement.metBy(user)) {
            return error(call, "Tier.Required", Map.of(
                    "required", requirement.describe(),
                    "current", user.tier().name(),
                    "message", "This needs the " + requirement.describe() + " plan. The user's plan is "
                            + user.tier().name() + "."), null);
        }
        String json;
        try {
            json = Json.write(tool.run(user, call.input()));
        } catch (RuntimeException e) {
            // Generic text for the model (no exception details: they could leak internals); the caller logs describe(e).
            return error(call, "Tool.Failed", Map.of("message", "The tool failed. Suggest trying again later."),
                    describe(e));
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > maxOutputBytes) {
            return error(call, "Tool.ResultTooLarge", Map.of("message", "The result was too large to use."), null);
        }
        return new ToolOutcome(new AiContent.ToolResult(call.id(), json, false), null, null);
    }

    /** "IllegalStateException: message at File.java:42": enough for the log without keeping the exception. */
    private static String describe(RuntimeException e) {
        StackTraceElement[] trace = e.getStackTrace();
        return trace.length == 0 ? e.toString() : e + " at " + trace[0];
    }

    private static ToolOutcome error(AiContent.ToolCall call, String code, Map<String, Object> details,
                                     String failure) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.putAll(details);
        return new ToolOutcome(new AiContent.ToolResult(call.id(), Json.write(body), true), code, failure);
    }
}