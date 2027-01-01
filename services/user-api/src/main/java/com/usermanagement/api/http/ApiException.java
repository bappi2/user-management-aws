package com.usermanagement.api.http;

import java.time.Instant;
import java.util.List;

/** Evently: Error + Result.Failure. Thrown by endpoints, turned into Problem Details by the router. */
public final class ApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final String title;
    private final List<ProblemDetails.FieldError> errors;
    private final Instant resetAt;

    public ApiException(int status, String code, String title, String detail, List<ProblemDetails.FieldError> errors) {
        this(status, code, title, detail, errors, null);
    }

    private ApiException(int status, String code, String title, String detail, List<ProblemDetails.FieldError> errors,
                         Instant resetAt) {
        super(detail, null, false, false); // no stack trace: expected outcomes, not bugs
        this.status = status;
        this.code = code;
        this.title = title;
        this.errors = errors == null ? null : List.copyOf(errors); // immutable copy
        this.resetAt = resetAt;
    }

    public static ApiException badRequest(String code, String title, String detail) {
        return new ApiException(400, code, title, detail, null);
    }

    public static ApiException validation(List<ProblemDetails.FieldError> errors) {
        return new ApiException(400, "Validation.Failed", "Validation failed", "One or more fields are invalid",
                List.copyOf(errors));
    }

    public static ApiException unauthorized() {
        return new ApiException(401, "Auth.Unauthorized", "Not signed in", "Missing or invalid user identity", null);
    }

    public static ApiException forbidden(String code, String title, String detail) {
        return new ApiException(403, code, title, detail, null);
    }

    public static ApiException notFound(String code, String title, String detail) {
        return new ApiException(404, code, title, detail, null);
    }

    /** 429: the tier's limit for this window is used up; the uses come back at {@code resetAt}. */
    public static ApiException quotaExceeded(Instant resetAt) {
        return new ApiException(429, "Quota.Exceeded", "Limit reached",
                "You have used all uses of this feature for now. They come back at " + resetAt + ".", null, resetAt);
    }
    
    /** 503: the AI model is temporarily unavailable (throttling, timeout); the use was refunded. */
    public static ApiException aiUnavailable() {
        return new ApiException(503, "Ai.Unavailable", "Assistant unavailable",
                "The assistant is busy right now. This question was not counted; please try again in a moment.", null);
    }

    /** 6.4c: the kill switch is off (DynamoDB item CONFIG#AI / SWITCH); nothing was counted. */
    public static ApiException aiDisabled() {
        return new ApiException(503, "Ai.Disabled", "Assistant paused",
                "The assistant is paused right now. This question was not counted; please try again later.", null);
    }
    
    public static ApiException serverError() {
        return new ApiException(500, "Server.Error", "Something went wrong", "Unexpected error", null);
    }

    public int status() {
        return status;
    }

    public ProblemDetails toProblemDetails(String requestId) {
        return new ProblemDetails("about:blank", title, status, getMessage(), code, requestId, errors,
                resetAt == null ? null : resetAt.toString());
    }
}
