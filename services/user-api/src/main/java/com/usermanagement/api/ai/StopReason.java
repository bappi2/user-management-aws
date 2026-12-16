package com.usermanagement.api.ai;

/** Why the model stopped. Each adapter maps its provider's values onto these. */
public enum StopReason {
    /** Finished its answer. */
    END_TURN,
    /** Wants us to run the tool calls in the response, then call again. */
    TOOL_USE,
    /** Hit maxTokens: the text is cut off. */
    MAX_TOKENS,
    /** The model itself declined to answer. */
    REFUSED,
    /** A guardrail intervened (6.2f). */
    BLOCKED,
    /** Anything we don't recognise. */
    OTHER
}