package com.usermanagement.api.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.usermanagement.api.AwsClients;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Real Bedrock calls (costs a fraction of a cent). SKIPPED unless BEDROCK_LIVE=1, so the pipeline never runs it:
 * BEDROCK_LIVE=1 AWS_REGION=us-west-2 mvn test -Dtest=BedrockLiveTest
 * Optional: BEDROCK_MODEL=us.amazon.nova-micro-v1:0 to try another model with the same code.
 */
@EnabledIfEnvironmentVariable(named = "BEDROCK_LIVE", matches = "1")
class BedrockLiveTest {

    private static final String MODEL = System.getenv().getOrDefault("BEDROCK_MODEL",
            "us.anthropic.claude-haiku-4-5-20251001-v1:0");

    private final AiClient ai = new BedrockConverseAiClient(AwsClients.bedrockRuntime(), MODEL);

    @Test
    void hello() {
        AiResponse response = ai.complete(new AiRequest("Answer in one short sentence.",
                List.of(AiMessage.user("Say hello.")), List.of(), 50));

        System.out.printf("%s | hello: %s | %s | %s%n", MODEL, response.text(), response.stopReason(),
                response.usage());
        assertEquals(StopReason.END_TURN, response.stopReason());
        assertFalse(response.text().isBlank());
    }

    /** Full tool round trip: model asks for the tool → we answer → model uses our number. */
    @Test
    void toolRoundTrip() {
        AiToolSpec usageTool = new AiToolSpec("get_my_usage",
                "Returns how many AI chat questions the signed-in user has left this week.",
                Map.of("type", "object", "properties", Map.of()));
        List<AiMessage> conversation = new ArrayList<>(List.of(AiMessage.user("How many questions do I have left?")));
        String system = "Answer only from tool results. Never invent numbers.";

        AiResponse first = ai.complete(new AiRequest(system, conversation, List.of(usageTool), 200));
        System.out.printf("%s | round 1: %s %s | %s%n", MODEL, first.stopReason(), first.toolCalls(), first.usage());
        assertEquals(StopReason.TOOL_USE, first.stopReason());
        AiContent.ToolCall call = first.toolCalls().get(0);
        assertEquals("get_my_usage", call.name());

        conversation.add(first.asMessage());
        conversation.add(new AiMessage(Role.USER,
                List.of(new AiContent.ToolResult(call.id(), "{\"used\":1,\"limit\":3,\"remaining\":2}", false))));
        AiResponse second = ai.complete(new AiRequest(system, conversation, List.of(usageTool), 200));

        System.out.printf("%s | round 2: %s | %s | %s%n", MODEL, second.text(), second.stopReason(), second.usage());
        assertEquals(StopReason.END_TURN, second.stopReason());
        assertFalse(second.text().isBlank());
    }
}