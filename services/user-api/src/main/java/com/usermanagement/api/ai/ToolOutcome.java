package com.usermanagement.api.ai;

/**
 * What happened when ToolRegistry ran one tool call: the result for the model, plus for the chat loop's log the
 * error code and, if the tool threw, a short description ("IllegalStateException: … at Foo.java:42").
 * {@code errorCode} null = success. (A String, not the exception: records should hold immutable values.)
 */
public record ToolOutcome(AiContent.ToolResult result, String errorCode, String failure) {

    public boolean succeeded() {
        return errorCode == null;
    }
}