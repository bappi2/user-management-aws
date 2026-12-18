package com.usermanagement.api.ai;

import java.util.Map;

/**
 * One block of a message. Provider-neutral: no AWS or Anthropic type may appear here (6.2 design, one-way door).
 * A message can hold several blocks, e.g. some text plus two tool calls in the same round.
 */
public sealed interface AiContent {

    /** Plain text, written by the user or the model. */
    record Text(String text) implements AiContent {}

    /** The model asks us to run a tool (model → us). {@code id} links the answer back to this call. */
    record ToolCall(String id, String name, Map<String, Object> input) implements AiContent {
        public ToolCall {
            input = Map.copyOf(JsonMaps.withoutNulls(input));
        }
    }

    /** Our answer to a ToolCall (us → model): the tool's result as JSON, or an error the model should explain. */
    record ToolResult(String toolCallId, String json, boolean error) implements AiContent {}
}