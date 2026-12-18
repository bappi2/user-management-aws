package com.usermanagement.api.ai;

/** Tokens of one model call (what we pay for). Logged for cost measurement, never the message text. */
public record AiUsage(int inputTokens, int outputTokens) {

    public static final AiUsage NONE = new AiUsage(0, 0);

    public AiUsage plus(AiUsage other) {
        return new AiUsage(inputTokens + other.inputTokens, outputTokens + other.outputTokens);
    }
}