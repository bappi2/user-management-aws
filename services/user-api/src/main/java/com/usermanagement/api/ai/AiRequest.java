package com.usermanagement.api.ai;

import java.util.List;

/** One call to the model: system prompt, conversation so far, the tools it may use, and an output cap. */
public record AiRequest(String system, List<AiMessage> messages, List<AiToolSpec> tools, int maxTokens) {

    public AiRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}