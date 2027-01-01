package com.usermanagement.api.ai;

/**
 * 6.4c: the assistant's kill switch, checked on every question BEFORE anything is counted or called (no quota,
 * no guardrail, no model). Neutral like AiClient: a DynamoDB item today (DynamoDbAiSwitch), a lambda in tests.
 */
@FunctionalInterface
public interface AiSwitch {

    boolean enabled();
}