package com.usermanagement.api.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.InternalServerErrorException;

/** 6.4c: kill switch item, 60 s cache, and what happens when DynamoDB fails (no network). */
class DynamoDbAiSwitchTest {

    private static final Duration TTL = Duration.ofSeconds(60);
    private static final Object NO_ITEM = new Object();

    /** Plays back scripted items ({@code enabled} values), NO_ITEM or exceptions, and counts the reads. */
    private static final class FakeDynamo implements DynamoDbClient {
        final Deque<Object> script = new ArrayDeque<>();
        GetItemRequest lastRequest;
        int reads;

        @Override
        public GetItemResponse getItem(GetItemRequest request) {
            reads++;
            lastRequest = request;
            Object next = script.poll();
            if (next instanceof RuntimeException e) {
                throw e;
            }
            if (next == NO_ITEM) {
                return GetItemResponse.builder().build();
            }
            return GetItemResponse.builder().item(Map.of(
                    "pk", AttributeValue.fromS("CONFIG#AI"), "sk", AttributeValue.fromS("SWITCH"),
                    "enabled", (AttributeValue) next)).build();
        }

        @Override
        public String serviceName() {
            return "dynamodb";
        }

        @Override
        public void close() {
            // nothing to close in a test double
        }
    }

    /** A clock the test moves by hand. */
    private static final class ManualClock extends Clock {
        Instant now = Instant.parse("2026-12-30T10:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final FakeDynamo dynamo = new FakeDynamo();
    private final ManualClock clock = new ManualClock();
    private final AiSwitch aiSwitch = new DynamoDbAiSwitch(dynamo, "usermanagement-beta", clock, TTL);

    /** The normal state: nobody ever switched it, so there is no item. */
    @Test
    void noItemMeansOnAndReadsTheRightKey() {
        dynamo.script.add(NO_ITEM);

        assertTrue(aiSwitch.enabled());
        assertEquals("usermanagement-beta", dynamo.lastRequest.tableName());
        assertEquals("CONFIG#AI", dynamo.lastRequest.key().get("pk").s());
        assertEquals("SWITCH", dynamo.lastRequest.key().get("sk").s());
    }

    @Test
    void enabledFalseMeansOff() {
        dynamo.script.add(AttributeValue.fromBool(false));

        assertFalse(aiSwitch.enabled());
    }

    @Test
    void cachesForTheTtlThenReadsAgain() {
        dynamo.script.add(NO_ITEM);
        dynamo.script.add(AttributeValue.fromBool(false));

        assertTrue(aiSwitch.enabled());
        clock.now = clock.now.plusSeconds(59);
        assertTrue(aiSwitch.enabled());          // still cached: no second read
        assertEquals(1, dynamo.reads);

        clock.now = clock.now.plusSeconds(1);   // 60 s after the first read
        assertFalse(aiSwitch.enabled());         // the put-item arrives
        assertEquals(2, dynamo.reads);
    }

    /** A typo must not leave the assistant running: {"S":"false"} instead of {"BOOL":false} → off. */
    @Test
    void notABoolMeansOff() {
        dynamo.script.add(AttributeValue.fromS("false"));

        assertFalse(aiSwitch.enabled());
    }

    /** An AWS hiccup must not take the feature down: never read yet → on; retried only after the TTL. */
    @Test
    void readFailureBeforeAnyReadMeansOnAndIsNotRetriedEveryRequest() {
        dynamo.script.add(InternalServerErrorException.builder().message("down").build());

        assertTrue(aiSwitch.enabled());
        assertTrue(aiSwitch.enabled());
        assertEquals(1, dynamo.reads);
    }

    @Test
    void readFailureKeepsTheLastValue() {
        dynamo.script.add(AttributeValue.fromBool(false));
        dynamo.script.add(InternalServerErrorException.builder().message("down").build());

        assertFalse(aiSwitch.enabled());
        clock.now = clock.now.plus(TTL);
        assertFalse(aiSwitch.enabled());         // switched off stays off during a DynamoDB hiccup
        assertEquals(2, dynamo.reads);
    }
}