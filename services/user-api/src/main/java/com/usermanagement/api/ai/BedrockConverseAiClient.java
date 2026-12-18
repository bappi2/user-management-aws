package com.usermanagement.api.ai;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.InternalServerException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelNotReadyException;
import software.amazon.awssdk.services.bedrockruntime.model.ModelTimeoutException;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceUnavailableException;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;

/**
 * AiClient on Amazon Bedrock's Converse API (one API for Claude, Nova, ...; the model is just {@code modelId},
 * e.g. "us.anthropic.claude-haiku-4-5-20251001-v1:0"). IAM: bedrock:InvokeModel on the inference profile + the
 * foundation models it routes to.
 *
 * <p>Temporary problems (throttling, timeouts, Bedrock 5xx, network) → AiUnavailableException → 503 + refund.
 * Everything else (AccessDenied, Validation, unknown model) is OUR bug or config: it is not caught, so it fails
 * loudly as a 500 and shows up in the logs instead of looking like a hiccup.
 */
public final class BedrockConverseAiClient implements AiClient {

    private final BedrockRuntimeClient bedrock;
    private final String modelId;

    public BedrockConverseAiClient(BedrockRuntimeClient bedrock, String modelId) {
        this.bedrock = bedrock;
        this.modelId = modelId;
    }

    @Override
    public AiResponse complete(AiRequest request) {
        try {
            return ConverseMapping.fromConverse(bedrock.converse(ConverseMapping.toConverse(modelId, request)));
        } catch (ThrottlingException | ServiceUnavailableException | ModelNotReadyException
                 | ModelTimeoutException | InternalServerException e) {
            throw new AiUnavailableException("Bedrock temporarily unavailable: " + e.getClass().getSimpleName(), e);
        } catch (SdkClientException e) {
            // Client side: call timeout (ApiCallTimeoutException), connection problems.
            throw new AiUnavailableException("Bedrock not reachable: " + e.getClass().getSimpleName(), e);
        }
    }
}