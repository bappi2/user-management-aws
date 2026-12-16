package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.usermanagement.api.ai.AiContent;
import com.usermanagement.api.ai.AiMessage;
import com.usermanagement.api.ai.AiRequest;
import com.usermanagement.api.ai.AiResponse;
import com.usermanagement.api.ai.AiUnavailableException;
import com.usermanagement.api.ai.AiUsage;
import com.usermanagement.api.ai.Role;
import com.usermanagement.api.ai.StopReason;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 6.2b step 1: the provider-neutral AI model types and the FakeAiClient used by later tests. */
class AiModelTest {

    @Test
    void textJoinsOnlyTextBlocks() {
        AiResponse response = new AiResponse(List.of(
                new AiContent.Text("Hello "),
                new AiContent.ToolCall("t1", "get_my_usage", Map.of()),
                new AiContent.Text("there")), StopReason.TOOL_USE, AiUsage.NONE);

        assertEquals("Hello there", response.text());
        assertEquals(1, response.toolCalls().size());
        assertEquals("get_my_usage", response.toolCalls().get(0).name());
    }

    @Test
    void asMessageIsAnAssistantTurnWithTheSameBlocks() {
        AiResponse response = FakeAiClient.toolCall("t1", "get_my_profile", Map.of());

        AiMessage message = response.asMessage();

        assertEquals(Role.ASSISTANT, message.role());
        assertEquals(response.content(), message.content());
    }

    /** Model JSON can contain null values; Map.copyOf alone would throw, so null entries are dropped. */
    @Test
    void toolCallInputDropsNullValuesAndIsImmutable() {
        Map<String, Object> input = new HashMap<>();
        input.put("filter", null);
        input.put("limit", 5);

        AiContent.ToolCall call = new AiContent.ToolCall("t1", "x", input);
        input.put("later", "change");

        assertEquals(Map.of("limit", 5), call.input(), "null dropped, later changes to the caller's map don't leak in");
        assertThrows(UnsupportedOperationException.class, () -> call.input().put("y", 1));
    }

    @Test
    void requestKeepsAnImmutableCopyOfTheConversation() {
        List<AiMessage> messages = new ArrayList<>(List.of(AiMessage.user("hi")));
        AiRequest request = new AiRequest("system", messages, null, 100);
        messages.add(AiMessage.assistant("later"));

        assertEquals(1, request.messages().size());
        assertTrue(request.tools().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> request.messages().add(AiMessage.user("x")));
    }

    @Test
    void usageAddsUp() {
        assertEquals(new AiUsage(15, 7), new AiUsage(10, 5).plus(new AiUsage(5, 2)));
    }

    @Test
    void fakeClientPlaysTheScriptInOrderAndRecordsRequests() {
        FakeAiClient ai = new FakeAiClient()
                .then(FakeAiClient.toolCall("t1", "get_my_usage", Map.of()))
                .thenFail(new AiUnavailableException("throttled", null));
        AiRequest request = new AiRequest("s", List.of(AiMessage.user("hi")), List.of(), 100);

        assertEquals(StopReason.TOOL_USE, ai.complete(request).stopReason());
        assertThrows(AiUnavailableException.class, () -> ai.complete(request));
        assertThrows(IllegalStateException.class, () -> ai.complete(request), "script exhausted");
        assertEquals(3, ai.requests().size());
    }
}