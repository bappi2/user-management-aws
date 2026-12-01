package com.usermanagement.api.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** RFC 9457 Problem Details + extensions: code (stable, for clients), requestId (for support), errors (per field). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProblemDetails(String type, String title, int status, String detail,
                             String code, String requestId, List<FieldError> errors) {

    public ProblemDetails {
        // immutable copy: nobody can change it afterwards
        errors = errors == null ? null : List.copyOf(errors); 
    }

    /** One validation failure. field = JSON property name (e.g. "firstName"). */
    public record FieldError(String field, String code, String message) {}
}


