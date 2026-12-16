package com.usermanagement.api.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseOutput;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.TokenUsage;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;

/**
 * 6.2b step 2: our neutral types ↔ Converse, without network. In package ai (not api like the other tests)
 * because ConverseMapping and Documents are package-private: only the Bedrock adapter may use them.
 */
class ConverseMappingTest {

    private static final String MODEL = "us.anthropic.claude-haiku-4-5-20251001-v1:0";

    @Test
    void requestCarriesModelSystemMessagesAndMaxTokens() {
        AiRequest request = new AiRequest("Be brief.",
                List.of(AiMessage.user("hi"), AiMessage.assistant("hello"), AiMessage.user("how many left?")),
                List.of(), 300);

        ConverseRequest converse = ConverseMapping.toConverse(MODEL, request);

        assertEquals(MODEL, converse.modelId());
        assertEquals("Be brief.", converse.system().get(0).text());
        assertEquals(3, converse.messages().size());
        assertEquals(ConversationRole.ASSISTANT, converse.messages().get(1).role());
        assertEquals("how many left?", converse.messages().get(2).content().get(0).text());
        assertEquals(300, converse.inferenceConfig().maxTokens());
    }

    /** Bedrock rejects an empty tool list, and a blank system prompt is left out. */
    @Test
    void noToolsMeansNoToolConfigAndBlankSystemIsOmitted() {
        ConverseRequest converse = ConverseMapping.toConverse(MODEL,
                new AiRequest(" ", List.of(AiMessage.user("hi")), List.of(), 100));

        assertNull(converse.toolConfig());
        assertTrue(converse.system().isEmpty());
    }

    @Test
    void toolsBecomeToolSpecsWithJsonSchema() {
        AiToolSpec spec = new AiToolSpec("get_my_usage", "Remaining questions",
                Map.of("type", "object", "properties", Map.of()));

        ConverseRequest converse = ConverseMapping.toConverse(MODEL,
                new AiRequest("s", List.of(AiMessage.user("hi")), List.of(spec), 100));

        var toolSpec = converse.toolConfig().tools().get(0).toolSpec();
        assertEquals("get_my_usage", toolSpec.name());
        assertEquals("Remaining questions", toolSpec.description());
        assertEquals("object", toolSpec.inputSchema().json().asMap().get("type").asString());
    }

    /** A tool round: the assistant's tool call and our result must reach Bedrock with the same id. */
    @Test
    void toolCallAndToolResultKeepTheirId() {
        AiMessage call = new AiMessage(Role.ASSISTANT,
                List.of(new AiContent.ToolCall("t1", "get_my_usage", Map.of("feature", "AI_CHAT"))));
        AiMessage result = new AiMessage(Role.USER, List.of(new AiContent.ToolResult("t1", "{\"used\":2}", false)));

        ConverseRequest converse = ConverseMapping.toConverse(MODEL,
                new AiRequest("s", List.of(AiMessage.user("hi"), call, result), List.of(), 100));

        ToolUseBlock use = converse.messages().get(1).content().get(0).toolUse();
        assertEquals("t1", use.toolUseId());
        assertEquals("AI_CHAT", use.input().asMap().get("feature").asString());
        var toolResult = converse.messages().get(2).content().get(0).toolResult();
        assertEquals("t1", toolResult.toolUseId());
        assertEquals("{\"used\":2}", toolResult.content().get(0).text());
    }

    @Test
    void responseWithTextAndToolUseIsTranslated() {
        ConverseResponse response = ConverseResponse.builder()
                .output(ConverseOutput.fromMessage(Message.builder().role(ConversationRole.ASSISTANT).content(
                        ContentBlock.fromText("Let me check."),
                        ContentBlock.fromToolUse(ToolUseBlock.builder().toolUseId("t9").name("get_my_usage")
                                .input(Document.fromMap(Map.of(
                                        "limit", Document.fromNumber(5),
                                        "ratio", Document.fromNumber(0.5),
                                        "tags", Document.fromList(List.of(Document.fromString("a"))))))
                                .build()))
                        .build()))
                .stopReason(software.amazon.awssdk.services.bedrockruntime.model.StopReason.TOOL_USE)
                .usage(TokenUsage.builder().inputTokens(120).outputTokens(30).totalTokens(150).build())
                .build();

        AiResponse ai = ConverseMapping.fromConverse(response);

        assertEquals("Let me check.", ai.text());
        assertEquals(StopReason.TOOL_USE, ai.stopReason());
        assertEquals(new AiUsage(120, 30), ai.usage());
        AiContent.ToolCall call = ai.toolCalls().get(0);
        assertEquals("t9", call.id());
        assertEquals(5L, call.input().get("limit"), "whole numbers become Long");
        assertEquals(0.5, call.input().get("ratio"));
        assertEquals(List.of("a"), call.input().get("tags"));
    }

    @Test
    void stopReasonsMapOntoOurs() {
        var bedrock = software.amazon.awssdk.services.bedrockruntime.model.StopReason.class;
        assertEquals(StopReason.END_TURN, ConverseMapping.toStopReason(Enum.valueOf(bedrock, "END_TURN")));
        assertEquals(StopReason.END_TURN, ConverseMapping.toStopReason(Enum.valueOf(bedrock, "STOP_SEQUENCE")));
        assertEquals(StopReason.MAX_TOKENS, ConverseMapping.toStopReason(Enum.valueOf(bedrock, "MAX_TOKENS")));
        assertEquals(StopReason.BLOCKED, ConverseMapping.toStopReason(Enum.valueOf(bedrock, "GUARDRAIL_INTERVENED")));
        assertEquals(StopReason.BLOCKED, ConverseMapping.toStopReason(Enum.valueOf(bedrock, "CONTENT_FILTERED")));
        assertEquals(StopReason.OTHER, ConverseMapping.toStopReason(null));
    }
}