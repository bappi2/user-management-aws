package com.usermanagement.api.ai;

import java.util.ArrayList;
import java.util.List;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.InferenceConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.Tool;
import software.amazon.awssdk.services.bedrockruntime.model.ToolConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.ToolInputSchema;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolSpecification;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;

/**
 * Our neutral types ↔ Bedrock Converse types. Pure functions (no network), so they are unit-tested directly.
 * This and BedrockConverseAiClient are the only places that know Bedrock exists.
 */
final class ConverseMapping {

    private ConverseMapping() {
    }

    static ConverseRequest toConverse(String modelId, AiRequest request) {
        ConverseRequest.Builder builder = ConverseRequest.builder()
                .modelId(modelId)
                .messages(request.messages().stream().map(ConverseMapping::toMessage).toList())
                .inferenceConfig(InferenceConfiguration.builder().maxTokens(request.maxTokens()).build());
        if (request.system() != null && !request.system().isBlank()) {
            builder.system(SystemContentBlock.fromText(request.system()));
        }
        // Bedrock rejects an empty tool list: only send toolConfig when there are tools.
        if (!request.tools().isEmpty()) {
            builder.toolConfig(ToolConfiguration.builder()
                    .tools(request.tools().stream().map(ConverseMapping::toTool).toList())
                    .build());
        }
        return builder.build();
    }

    private static Message toMessage(AiMessage message) {
        return Message.builder()
                .role(message.role() == Role.USER ? ConversationRole.USER : ConversationRole.ASSISTANT)
                .content(message.content().stream().map(ConverseMapping::toBlock).toList())
                .build();
    }

    private static ContentBlock toBlock(AiContent content) {
        return switch (content) {
            case AiContent.Text t -> ContentBlock.fromText(t.text());
            case AiContent.ToolCall call -> ContentBlock.fromToolUse(ToolUseBlock.builder()
                    .toolUseId(call.id())
                    .name(call.name())
                    .input(Documents.toDocument(call.input()))
                    .build());
            // The result travels as text (our JSON). We don't set Converse's "status" field: not every model
            // supports it; our error results carry a "code" in the JSON instead, which every model can read.
            case AiContent.ToolResult result -> ContentBlock.fromToolResult(ToolResultBlock.builder()
                    .toolUseId(result.toolCallId())
                    .content(ToolResultContentBlock.fromText(result.json()))
                    .build());
        };
    }

    private static Tool toTool(AiToolSpec spec) {
        return Tool.fromToolSpec(ToolSpecification.builder()
                .name(spec.name())
                .description(spec.description())
                .inputSchema(ToolInputSchema.fromJson(Documents.toDocument(spec.inputSchema())))
                .build());
    }

    static AiResponse fromConverse(ConverseResponse response) {
        List<AiContent> content = new ArrayList<>();
        if (response.output() != null && response.output().message() != null) {
            for (ContentBlock block : response.output().message().content()) {
                if (block.text() != null) {
                    content.add(new AiContent.Text(block.text()));
                } else if (block.toolUse() != null) {
                    ToolUseBlock use = block.toolUse();
                    content.add(new AiContent.ToolCall(use.toolUseId(), use.name(), Documents.toMap(use.input())));
                }
                // Other block types (e.g. reasoning) are ignored: the chat only uses text and tool calls.
            }
        }
        AiUsage usage = response.usage() == null
                ? AiUsage.NONE
                : new AiUsage(orZero(response.usage().inputTokens()), orZero(response.usage().outputTokens()));
        return new AiResponse(content, toStopReason(response.stopReason()), usage);
    }

    static StopReason toStopReason(software.amazon.awssdk.services.bedrockruntime.model.StopReason reason) {
        if (reason == null) {
            return StopReason.OTHER;
        }
        return switch (reason) {
            case END_TURN, STOP_SEQUENCE -> StopReason.END_TURN;
            case TOOL_USE -> StopReason.TOOL_USE;
            case MAX_TOKENS -> StopReason.MAX_TOKENS;
            case GUARDRAIL_INTERVENED, CONTENT_FILTERED -> StopReason.BLOCKED;
            default -> StopReason.OTHER;
        };
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}