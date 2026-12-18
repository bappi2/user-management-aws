package com.usermanagement.api.http;

import java.util.ArrayList;
import java.util.List;

/** Tiny FluentValidation-style builder. Collects all errors, then throws once. */
public final class Validation {

    private final List<ProblemDetails.FieldError> errors = new ArrayList<>();

    /** field = JSON name ("firstName"), label = for humans ("First name"). */
    public Validation notBlank(String field, String label, String value) {
        if (value == null || value.isBlank()) {
            errors.add(new ProblemDetails.FieldError(field, "Validation.Required", label + " must not be empty"));
        }
        return this;
    }
    public Validation maxLength(String field, String label, String value, int max) {
        if (value != null && value.trim().length() > max) {
            errors.add(new ProblemDetails.FieldError(field, "Validation.TooLong",
                    label + " must be at most " + max + " characters"));
        }
        return this;
    }


    public Validation atLeast(String field, String label, Integer value, int min) {
        if (value == null || value < min) {
            errors.add(new ProblemDetails.FieldError(field, "Validation.TooSmall",
                    label + " must be a number of at least " + min));
        }
        return this;
    }

    /** Any other rule: adds the error when {@code valid} is false (lists, cross-field rules). */
    public Validation rule(boolean valid, String field, String code, String message) {
        if (!valid) {
            errors.add(new ProblemDetails.FieldError(field, code, message));
        }
        return this;
    }

    public void throwIfInvalid() {
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
    }
}