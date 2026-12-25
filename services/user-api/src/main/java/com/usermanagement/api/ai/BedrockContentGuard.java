package com.usermanagement.api.ai;

import java.util.List;
import java.util.Objects;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ApplyGuardrailResponse;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailAction;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailAssessment;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentFilter;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentPolicyAction;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailContentSource;
import software.amazon.awssdk.services.bedrockruntime.model.GuardrailUsage;
import software.amazon.awssdk.services.bedrockruntime.model.InternalServerException;
import software.amazon.awssdk.services.bedrockruntime.model.ServiceUnavailableException;
import software.amazon.awssdk.services.bedrockruntime.model.ThrottlingException;

/**
 * ContentGuard on Amazon Bedrock Guardrails, via the standalone ApplyGuardrail API (NOT {@code guardrailConfig}
 * on Converse: that would re-check the whole conversation on every model call of the loop). The guardrail and
 * its version are created by CDK ({@code ai.guardrail} in environments.ts). IAM: bedrock:ApplyGuardrail on that
 * guardrail only.
 *
 * <p>Errors like BedrockConverseAiClient: temporary → AiUnavailableException (503 + refund); everything else
 * (AccessDenied, wrong id/version) is our config bug → not caught, a loud 500.
 */
public final class BedrockContentGuard implements ContentGuard {

    private final BedrockRuntimeClient bedrock;
    private final String guardrailId;
    private final String guardrailVersion;

    public BedrockContentGuard(BedrockRuntimeClient bedrock, String guardrailId, String guardrailVersion) {
        this.bedrock = bedrock;
        this.guardrailId = guardrailId;
        this.guardrailVersion = guardrailVersion;
    }

    @Override
    public GuardVerdict check(Source source, String text) {
        ApplyGuardrailRequest request = ApplyGuardrailRequest.builder()
                .guardrailIdentifier(guardrailId)
                .guardrailVersion(guardrailVersion)
                .source(source == Source.INPUT ? GuardrailContentSource.INPUT : GuardrailContentSource.OUTPUT)
                .content(GuardrailContentBlock.builder().text(block -> block.text(text)).build())
                .build();
        try {
            return verdict(bedrock.applyGuardrail(request));
        } catch (ThrottlingException | ServiceUnavailableException | InternalServerException e) {
            throw new AiUnavailableException("Guardrail temporarily unavailable: " + e.getClass().getSimpleName(), e);
        } catch (SdkClientException e) {
            throw new AiUnavailableException("Guardrail not reachable: " + e.getClass().getSimpleName(), e);
        }
    }

    static GuardVerdict verdict(ApplyGuardrailResponse response) {
        boolean blocked = response.action() == GuardrailAction.GUARDRAIL_INTERVENED;
        List<String> filters = response.assessments().stream()
                .map(GuardrailAssessment::contentPolicy)
                .filter(Objects::nonNull)
                .flatMap(policy -> policy.filters().stream())
                .filter(filter -> filter.action() == GuardrailContentPolicyAction.BLOCKED)
                .map(GuardrailContentFilter::typeAsString)
                .distinct()
                .toList();
        return new GuardVerdict(blocked, billedUnits(response.usage()), filters);
    }

    /** Every PAID policy bills its own units (word filters and the free PII regexes cost nothing). */
    private static int billedUnits(GuardrailUsage usage) {
        if (usage == null) {
            return 0;
        }
        return orZero(usage.contentPolicyUnits()) + orZero(usage.topicPolicyUnits())
                + orZero(usage.sensitiveInformationPolicyUnits()) + orZero(usage.contextualGroundingPolicyUnits());
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
