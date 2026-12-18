package com.usermanagement.api.ai;

import java.util.List;

/** One turn of the conversation. Blocks are kept as an immutable copy. */
public record AiMessage(Role role, List<AiContent> content) {

    public AiMessage {
        content = content == null ? List.of() : List.copyOf(content);
    }

    public static AiMessage user(String text) {
        return new AiMessage(Role.USER, List.of(new AiContent.Text(text)));
    }

    public static AiMessage assistant(String text) {
        return new AiMessage(Role.ASSISTANT, List.of(new AiContent.Text(text)));
    }
}