package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.usermanagement.api.ai.AiContent;
import com.usermanagement.api.ai.AiTool;
import com.usermanagement.api.ai.Requirement;
import com.usermanagement.api.ai.ToolOutcome;
import com.usermanagement.api.ai.ToolRegistry;
import com.usermanagement.api.ai.tools.GetMyProfileTool;
import com.usermanagement.api.ai.tools.GetMyUsageTool;
import com.usermanagement.api.ai.tools.ProDemoTool;
import com.usermanagement.api.http.Json;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** 6.2c: the tool registry never throws, checks requirements BEFORE running, and the demo tools. */
class ToolRegistryTest {

    private static final int MAX_BYTES = 8192;

    private final User free = new User("free-1", "f@example.com", "Fay", "Free", Tier.FREE, 0);
    private final User pro = new User("pro-1", "p@example.com", "Pat", "Pro", Tier.PRO, 0);

    private final InMemoryUsageRepository usages = new InMemoryUsageRepository();
    private final Quotas quotas = new Quotas(usages,
            Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC));

    /** A test tool whose behavior is a lambda; counts its runs. */
    private static final class TestTool implements AiTool {
        private final String name;
        private final Requirement requirement;
        private final Function<User, Object> body;
        private int runs;

        TestTool(String name, Requirement requirement, Function<User, Object> body) {
            this.name = name;
            this.requirement = requirement;
            this.body = body;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return "test tool " + name;
        }

        @Override
        public String label() {
            return "Test " + name;
        }

        @Override
        public Map<String, Object> inputSchema() {
            return Map.of("type", "object", "properties", Map.of());
        }

        @Override
        public Requirement requires() {
            return requirement;
        }

        @Override
        public Object run(User user, Map<String, Object> input) {
            runs++;
            return body.apply(user);
        }
    }

    private static AiContent.ToolCall call(String name) {
        return new AiContent.ToolCall("t1", name, Map.of());
    }

    private static JsonNode json(ToolOutcome outcome) {
        try {
            return Json.MAPPER.readTree(outcome.result().json());
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void specsListEveryToolInOrderIncludingLockedOnes() {
        ToolRegistry registry = new ToolRegistry(List.of(new GetMyProfileTool(), new GetMyUsageTool(quotas),
                new ProDemoTool()), MAX_BYTES);

        assertEquals(List.of("get_my_profile", "get_my_usage", "get_pro_insight"),
                registry.specs().stream().map(spec -> spec.name()).toList());
        assertEquals("object", registry.specs().get(0).inputSchema().get("type"));
    }

    @Test
    void successReturnsTheToolResultAsJsonWithTheCallId() {
        ToolRegistry registry = new ToolRegistry(List.of(new GetMyProfileTool()), MAX_BYTES);

        ToolOutcome outcome = registry.run(free, call("get_my_profile"));

        assertTrue(outcome.succeeded());
        assertEquals("t1", outcome.result().toolCallId());
        assertFalse(outcome.result().error());
        assertEquals("Fay", json(outcome).get("firstName").asText());
        assertEquals("FREE", json(outcome).get("plan").asText());
    }

    @Test
    void unknownToolIsAnErrorResultNotAnException() {
        ToolOutcome outcome = new ToolRegistry(List.of(), MAX_BYTES).run(free, call("delete_everything"));

        assertEquals("Tool.Unknown", outcome.errorCode());
        assertTrue(outcome.result().error());
        assertEquals("Tool.Unknown", json(outcome).get("code").asText());
    }

    /** The PRO tool must not even run for a FREE user. */
    @Test
    void unmetTierBlocksBeforeRunning() {
        TestTool proOnly = new TestTool("pro_only", Requirement.tier(Tier.PRO), user -> Map.of("secret", 42));
        ToolRegistry registry = new ToolRegistry(List.of(proOnly), MAX_BYTES);

        ToolOutcome outcome = registry.run(free, call("pro_only"));

        assertEquals("Tier.Required", outcome.errorCode());
        assertEquals("PRO", json(outcome).get("required").asText());
        assertEquals("FREE", json(outcome).get("current").asText());
        assertEquals(0, proOnly.runs);

        assertTrue(registry.run(pro, call("pro_only")).succeeded());
        assertEquals(1, proOnly.runs);
    }

    /** The model gets a generic message; the details go to the caller for the log. */
    @Test
    void failingToolIsAGenericErrorWithDetailsForTheLog() {
        IllegalStateException boom = new IllegalStateException("table usermanagement-beta not found");
        ToolRegistry registry = new ToolRegistry(List.of(
                new TestTool("broken", Requirement.none(), user -> {
                    throw boom;
                })), MAX_BYTES);

        ToolOutcome outcome = registry.run(free, call("broken"));

        assertEquals("Tool.Failed", outcome.errorCode());
        assertTrue(outcome.failure().startsWith("java.lang.IllegalStateException: table usermanagement-beta"),
                "the log gets the details");
        assertFalse(outcome.result().json().contains("usermanagement-beta"), "no internals leak to the model");
    }

    @Test
    void tooLargeResultIsRejected() {
        ToolRegistry registry = new ToolRegistry(List.of(
                new TestTool("huge", Requirement.none(), user -> Map.of("data", "x".repeat(10_000)))), MAX_BYTES);

        ToolOutcome outcome = registry.run(free, call("huge"));

        assertEquals("Tool.ResultTooLarge", outcome.errorCode());
        assertNull(outcome.failure());
    }

    @Test
    void namesMustBeSnakeCaseAndUnique() {
        TestTool bad = new TestTool("Get-Profile", Requirement.none(), user -> "x");
        TestTool one = new TestTool("same", Requirement.none(), user -> "x");
        TestTool two = new TestTool("same", Requirement.none(), user -> "y");

        assertThrows(IllegalArgumentException.class, () -> new ToolRegistry(List.of(bad), MAX_BYTES));
        assertThrows(IllegalArgumentException.class, () -> new ToolRegistry(List.of(one, two), MAX_BYTES));
    }

    @Test
    void usageToolShowsTheSameNumbersAsMe() {
        quotas.consume(free, QuotaFeature.AI_CHAT);
        ToolRegistry registry = new ToolRegistry(List.of(new GetMyUsageTool(quotas)), MAX_BYTES);

        JsonNode chat = json(registry.run(free, call("get_my_usage"))).get("AI_CHAT");

        assertEquals(1, chat.get("used").asInt());
        assertEquals(3, chat.get("limit").asInt());
        assertEquals(2, chat.get("remaining").asInt());
        assertEquals("2026-12-08T10:00:00Z", chat.get("resetAt").asText());
        assertEquals(7, chat.get("windowDays").asInt()); // "how many per week?" needs the window length
    }
    @Test
    void proDemoToolNeedsPro() {
        ToolRegistry registry = new ToolRegistry(List.of(new ProDemoTool()), MAX_BYTES);

        assertEquals("Tier.Required", registry.run(free, call("get_pro_insight")).errorCode());
        assertTrue(json(registry.run(pro, call("get_pro_insight"))).get("insight").asText().contains("Pat"));
    }
}