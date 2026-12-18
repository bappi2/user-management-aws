package com.usermanagement.api.ai;

import java.util.ArrayList;
import java.util.List;

/** The model's answer to one AiRequest. */
public record AiResponse(List<AiContent> content, StopReason stopReason, AiUsage usage) {

    public AiResponse {
        content = content == null ? List.of() : List.copyOf(content);
        usage = usage == null ? AiUsage.NONE : usage;
    }

    /** All text blocks joined (empty string if there are none). */
    public String text() {
        StringBuilder text = new StringBuilder();
        for (AiContent block : content) {
            if (block instanceof AiContent.Text t) {
                text.append(t.text());
            }
        }
        return text.toString();
    }

    /** The tool calls the model asked for in this response (empty unless stopReason is TOOL_USE). */
    public List<AiContent.ToolCall> toolCalls() {
        List<AiContent.ToolCall> calls = new ArrayList<>();
        for (AiContent block : content) {
            if (block instanceof AiContent.ToolCall call) {
                calls.add(call);
            }
        }
        return List.copyOf(calls);
    }

    /** The response as a message, to append to the conversation before the next round. */
    public AiMessage asMessage() {
        return new AiMessage(Role.ASSISTANT, content);
    }
}