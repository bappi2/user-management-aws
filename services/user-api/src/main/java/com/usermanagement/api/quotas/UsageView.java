package com.usermanagement.api.quotas;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Usage as JSON for clients: {"used":1,"limit":3,"remaining":2,"resetAt":"2026-12-09T00:27:35Z"} (no resetAt if unused). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UsageView(int used, int limit, int remaining, String resetAt) {

    public static UsageView of(Usage usage) {
        return new UsageView(usage.used(), usage.limit(), usage.remaining(),
                usage.resetAt() == null ? null : usage.resetAt().toString());
    }
}
