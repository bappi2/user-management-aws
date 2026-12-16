package com.usermanagement.api.ai;

import java.time.Duration;

/**
 * Limits of one chat question (6.2 design, all two-way doors: tune them after the model comparison).
 *
 * @param maxToolRounds rounds in which the model may run tools (one round may run several tools)
 * @param timeBudget    no new tool round starts after this; the model then answers with what it has
 * @param maxTokens     output cap per model call
 */
public record ChatSettings(int maxToolRounds, Duration timeBudget, int maxTokens) {

    public static final ChatSettings DEFAULTS = new ChatSettings(5, Duration.ofSeconds(20), 1024);
}