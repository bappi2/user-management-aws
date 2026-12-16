package com.usermanagement.api.ai;

/**
 * The model could not be reached or answered with a temporary error (timeout, throttling, 5xx).
 * ChatService turns it into 503 Ai.Unavailable and refunds the quota.
 */
public class AiUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AiUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}