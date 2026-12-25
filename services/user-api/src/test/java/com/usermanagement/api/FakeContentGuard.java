package com.usermanagement.api;

import com.usermanagement.api.ai.ContentGuard;
import com.usermanagement.api.ai.GuardVerdict;
import java.util.ArrayList;
import java.util.List;

/** Records every check; blocks one source or fails on demand. For unit tests only: no Bedrock. */
class FakeContentGuard implements ContentGuard {

    record Check(Source source, String text) {}

    private final List<Check> checks = new ArrayList<>();
    private Source blockOn;
    private RuntimeException failure;

    /** Every check of this source blocks (with filter PROMPT_ATTACK on INPUT, INSULTS on OUTPUT). */
    FakeContentGuard blocking(Source source) {
        this.blockOn = source;
        return this;
    }

    /** Every check throws this (e.g. AiUnavailableException). */
    FakeContentGuard failing(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    @Override
    public GuardVerdict check(Source source, String text) {
        checks.add(new Check(source, text));
        if (failure != null) {
            throw failure;
        }
        int units = Math.max(1, (text.length() + 999) / 1000);   // like Bedrock: 1 unit per 1,000 characters
        if (source == blockOn) {
            return new GuardVerdict(true, units, List.of(source == Source.INPUT ? "PROMPT_ATTACK" : "INSULTS"));
        }
        return new GuardVerdict(false, units, List.of());
    }

    List<Check> checks() {
        return List.copyOf(checks);
    }
}
