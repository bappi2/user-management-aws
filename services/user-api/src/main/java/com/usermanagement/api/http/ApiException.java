package com.usermanagement.api.http;

import java.util.List;



/** Evently: Error + Result.Failure. Thrown by endpoints, turned into Problem Details by the router. */
public final class ApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final String title;
    private final List<ProblemDetails.FieldError> errors;

    public ApiException(int status, String code, String title, String detail, List<ProblemDetails.FieldError> errors) {
        super(detail, null, false, false); // no stack trace: expected outcomes, not bugs
        this.status = status;
        this.code = code;
        this.title = title;
        this.errors = errors == null ? null : List.copyOf(errors); // immutable copy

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

    public static ApiException serverError() {
        return new ApiException(500, "Server.Error", "Something went wrong", "Unexpected error", null);
    }

    public int status() {
        return status;
    }

    public ProblemDetails toProblemDetails(String requestId) {
        return new ProblemDetails("about:blank", title, status, getMessage(), code, requestId, errors);
    }
}
