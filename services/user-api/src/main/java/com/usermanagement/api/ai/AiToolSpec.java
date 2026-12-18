package com.usermanagement.api.ai;

import java.util.Map;

/** What the model is told about one tool: its name, when to use it, and its input as JSON Schema. */
public record AiToolSpec(String name, String description, Map<String, Object> inputSchema) {

    public AiToolSpec {
        inputSchema = Map.copyOf(JsonMaps.withoutNulls(inputSchema));
    }
}