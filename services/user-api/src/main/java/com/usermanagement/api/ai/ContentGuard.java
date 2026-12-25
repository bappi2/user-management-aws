package com.usermanagement.api.ai;

/**
 * 6.2f: a content check OUTSIDE the model (it doesn't depend on the model obeying its prompt). Provider-neutral
 * like AiClient: Bedrock Guardrails today (BedrockContentGuard), FakeContentGuard in tests, OFF when the stage
 * has {@code ai.guardrail: false}.
 *
 * <p>ChatService calls it exactly TWICE per question, around the agent loop, never inside it (every round
 * resends the whole conversation, so a per-call check would pay for the same text up to 6 times):
 * <ol>
 *   <li>INPUT: the newest user message, before the first model call (prompt attack + content filters)</li>
 *   <li>OUTPUT: the final reply, after the loop (content filters)</li>
 * </ol>
 */
public interface ContentGuard {

    enum Source { INPUT, OUTPUT }

    /**
     * @return the verdict; temporary problems (throttling, timeout, 5xx) → AiUnavailableException (503 + refund:
     *     fail closed, the question is never answered unchecked)
     */
    GuardVerdict check(Source source, String text);

    /** false only for OFF: the log line then says "guardrail":"off". */
    default boolean enabled() {
        return true;
    }

    /** Stage without a guardrail: nothing is checked, nothing is billed. */
    ContentGuard OFF = new ContentGuard() {
        @Override
        public GuardVerdict check(Source source, String text) {
            return GuardVerdict.PASSED;
        }

        @Override
        public boolean enabled() {
            return false;
        }
    };
}
