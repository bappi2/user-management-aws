package com.usermanagement.api.ai;

/**
 * The only door to a model provider (6.2 design). Implementations: BedrockConverseAiClient (6.2b),
 * FakeAiClient (tests). Switching provider = a new implementation; ChatService and the tools never change.
 */
public interface AiClient {

    /** One model call. Throws AiUnavailableException on timeout, throttling or a provider 5xx. */
    AiResponse complete(AiRequest request);
}