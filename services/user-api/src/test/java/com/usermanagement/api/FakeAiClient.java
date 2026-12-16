package com.usermanagement.api;

import com.usermanagement.api.ai.AiClient;
import com.usermanagement.api.ai.AiContent;
import com.usermanagement.api.ai.AiRequest;
import com.usermanagement.api.ai.AiResponse;
import com.usermanagement.api.ai.AiUsage;
import com.usermanagement.api.ai.StopReason;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** Plays back scripted answers in order and records every request. For unit tests only: no Bedrock. */
class FakeAiClient implements AiClient {

    private final Deque<Object> script = new ArrayDeque<>();
    private final List<AiRequest> requests = new ArrayList<>();

    /** Next call returns this response. */
    FakeAiClient then(AiResponse response) {
        script.add(response);
        return this;
    }

    /** Next call throws this (e.g. AiUnavailableException). */
    FakeAiClient thenFail(RuntimeException failure) {
        script.add(failure);
        return this;
    }

    @Override
    public AiResponse complete(AiRequest request) {
        requests.add(request);
        Object next = script.poll();
        if (next == null) {
            throw new IllegalStateException("FakeAiClient: no scripted response left for call " + requests.size());
        }
        if (next instanceof RuntimeException failure) {
            throw failure;
        }
        return (AiResponse) next;
    }

    List<AiRequest> requests() {
        return List.copyOf(requests);
    }

    /** A final text answer. */
    static AiResponse text(String text) {
        return new AiResponse(List.of(new AiContent.Text(text)), StopReason.END_TURN, new AiUsage(10, 5));
    }

    /** The model asks for one tool. */
    static AiResponse toolCall(String id, String name, Map<String, Object> input) {
        return new AiResponse(List.of(new AiContent.ToolCall(id, name, input)), StopReason.TOOL_USE,
                new AiUsage(10, 5));
    }
}