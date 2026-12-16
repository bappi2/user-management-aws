package com.usermanagement.api.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.AccessDeniedException;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;

/** 6.2b step 2: which Bedrock errors become 503 Ai.Unavailable (temporary) and which stay loud (our bug). */
class BedrockConverseAiClientTest {

    private static final AiRequest HELLO = new AiRequest("s", List.of(AiMessage.user("hi")), List.of(), 50);

    /** A BedrockRuntimeClient whose converse() always throws the given exception. */
    private static BedrockRuntimeClient failingWith(RuntimeException failure) {
        return new BedrockRuntimeClient() {
            @Override
            public ConverseResponse converse(ConverseRequest request) {
                throw failure;
            }

            @Override
            public String serviceName() {
                return "bedrock-runtime";
            }

            @Override
            public void close() {
                // nothing to close in a test double
            }
        };
    }

    @Test
    void throttlingIsTemporary() {
        AiClient ai = new BedrockConverseAiClient(failingWith(ThrottlingException.builder().message("slow down").build()),
                "m");

        AiUnavailableException e = assertThrows(AiUnavailableException.class, () -> ai.complete(HELLO));
        assertEquals("Bedrock temporarily unavailable: ThrottlingException", e.getMessage());
    }

    @Test
    void clientTimeoutIsTemporary() {
        AiClient ai = new BedrockConverseAiClient(failingWith(ApiCallTimeoutException.create(25_000)), "m");

        assertThrows(AiUnavailableException.class, () -> ai.complete(HELLO));
    }

    /** Wrong model id, missing IAM permission, quota 0: config bugs must NOT look like a hiccup (no refund). */
    @Test
    void accessDeniedStaysLoud() {
        AiClient ai = new BedrockConverseAiClient(failingWith(AccessDeniedException.builder().message("no").build()),
                "m");

        assertThrows(AccessDeniedException.class, () -> ai.complete(HELLO));
    }
}