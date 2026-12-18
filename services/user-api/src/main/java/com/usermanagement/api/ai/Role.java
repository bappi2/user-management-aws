package com.usermanagement.api.ai;

/** Who wrote a message in the conversation. Tool results travel inside a USER message (as in Converse/Anthropic). */
public enum Role {
    USER,
    ASSISTANT
}