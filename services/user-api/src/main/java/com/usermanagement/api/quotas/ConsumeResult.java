package com.usermanagement.api.quotas;

/**
 * Outcome of trying to use a metered feature once.
 * allowed = true: the use was counted, usage is the new state. allowed = false: limit reached, usage.resetAt() says when
 * the window ends.
 */
public record ConsumeResult(boolean allowed, Usage usage) {}
