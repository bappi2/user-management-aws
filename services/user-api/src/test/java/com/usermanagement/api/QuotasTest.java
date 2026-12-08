package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.usermanagement.api.http.ApiException;
import com.usermanagement.api.http.ProblemDetails;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.quotas.Usage;
import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuotasTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final QuotaFeature CHAT = QuotaFeature.AI_CHAT; // FREE 3, PRO 100 per 7 days

    private final User free = new User("free-1", "f@example.com", "Fay", "Free", Tier.FREE, 0);
    private final User pro = new User("pro-1", "p@example.com", "Pat", "Pro", Tier.PRO, 0);

    private InMemoryUsageRepository usages;

    @BeforeEach
    void setUp() {
        usages = new InMemoryUsageRepository();
    }

    /** Quotas whose clock says {@code NOW + offset}: lets a test jump ahead in time. */
    private Quotas at(Duration offset) {
        return new Quotas(usages, Clock.fixed(NOW.plus(offset), ZoneOffset.UTC));
    }

    @Test
    void firstUseStartsTheWindow() {
        Usage usage = at(Duration.ZERO).consume(free, CHAT);

        assertEquals(1, usage.used());
        assertEquals(3, usage.limit());
        assertEquals(NOW.plus(Duration.ofDays(7)), usage.resetAt());
    }

    @Test
    void freeUserGetsThreeThenQuotaExceeded() {
        Quotas quotas = at(Duration.ZERO);
        quotas.consume(free, CHAT);
        quotas.consume(free, CHAT);
        quotas.consume(free, CHAT);

        ApiException e = assertThrows(ApiException.class, () -> quotas.consume(free, CHAT));
        ProblemDetails problem = e.toProblemDetails("req-1");
        assertEquals(429, problem.status());
        assertEquals("Quota.Exceeded", problem.code());
        assertEquals("2026-12-08T10:00:00Z", problem.resetAt()); // first use + 7 days
    }

    @Test
    void proUserHasAHigherLimit() {
        Quotas quotas = at(Duration.ZERO);
        for (int i = 0; i < 4; i++) {
            quotas.consume(pro, CHAT);
        }
        assertEquals(4, quotas.find(pro, CHAT).used());
    }

    @Test
    void windowCountsFromFirstUseNotFromLast() {
        at(Duration.ZERO).consume(free, CHAT);
        Usage later = at(Duration.ofDays(3)).consume(free, CHAT);

        assertEquals(2, later.used());
        assertEquals(NOW.plus(Duration.ofDays(7)), later.resetAt()); // unchanged by the second use
    }

    @Test
    void afterTheWindowAllUsesComeBack() {
        Quotas quotas = at(Duration.ZERO);
        quotas.consume(free, CHAT);
        quotas.consume(free, CHAT);
        quotas.consume(free, CHAT);

        Usage fresh = at(Duration.ofDays(7).plusSeconds(1)).consume(free, CHAT);

        assertEquals(1, fresh.used());
    }

    @Test
    void refundGivesTheUseBack() {
        Quotas quotas = at(Duration.ZERO);
        quotas.consume(free, CHAT);
        quotas.consume(free, CHAT);
        Usage third = quotas.consume(free, CHAT);

        assertTrue(quotas.refund(free, third));   // e.g. the AI call failed
        assertEquals(2, quotas.find(free, CHAT).used());
        quotas.consume(free, CHAT);                // the refunded use can be used again
    }

    @Test
    void refundDoesNotTouchANewerWindow() {
        Usage oldUse = at(Duration.ZERO).consume(free, CHAT);
        at(Duration.ofDays(8)).consume(free, CHAT); // new window started

        assertFalse(at(Duration.ofDays(8)).refund(free, oldUse));
        assertEquals(1, at(Duration.ofDays(8)).find(free, CHAT).used());
    }

    @Test
    void findWithoutAnyUseIsZeroWithoutResetAt() {
        Usage usage = at(Duration.ZERO).find(free, CHAT);

        assertEquals(0, usage.used());
        assertEquals(3, usage.remaining());
        assertNull(usage.resetAt());
    }
}
