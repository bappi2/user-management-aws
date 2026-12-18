package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.usermanagement.api.quotas.ConsumeResult;
import com.usermanagement.api.quotas.DynamoDbUsageRepository;
import com.usermanagement.api.quotas.QuotaFeature;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * SDK retry after a lost response: DynamoDB applied the first attempt, the SDK resends the same request, and the
 * condition refuses it. Seen from our code: ConditionalCheckFailedException whose old item carries OUR operation id.
 * That must count as success (counted once), not as "full" or "start a new window" (counted twice).
 */
class DynamoDbUsageRepositoryRetryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final QuotaFeature CHAT = QuotaFeature.AI_CHAT;
    private static final long OPEN_WINDOW_START = NOW.minusSeconds(3600).getEpochSecond();

    /** Plays back one scripted answer per UpdateItem call and records the requests. */
    private static final class ScriptedDynamoDb implements DynamoDbClient {
        final Deque<Function<UpdateItemRequest, UpdateItemResponse>> script = new ArrayDeque<>();
        final List<UpdateItemRequest> requests = new ArrayList<>();

        @Override
        public UpdateItemResponse updateItem(UpdateItemRequest request) {
            requests.add(request);
            return script.remove().apply(request);
        }

        @Override
        public String serviceName() {
            return "dynamodb";
        }

        @Override
        public void close() {
            // nothing to close
        }
    }

    private final ScriptedDynamoDb dynamo = new ScriptedDynamoDb();
    private final DynamoDbUsageRepository repository = new DynamoDbUsageRepository(dynamo, "table");

    @Test
    void retriedCountIsCountedOnce() {
        // First attempt raised used 1 → 2, response lost; the retry finds our id already on the item.
        dynamo.script.add(request -> {
            throw refused(item(2, OPEN_WINDOW_START, "lastConsumeId", op(request)));
        });

        ConsumeResult result = repository.consume("u1", CHAT, 3, NOW);

        assertTrue(result.allowed());
        assertEquals(2, result.usage().used());
        assertEquals(1, dynamo.requests.size());   // no second count, no new window
    }

    @Test
    void retriedNewWindowIsCountedOnce() {
        dynamo.script.add(request -> {
            throw refused(Map.of());   // no item yet → start a new window
        });
        dynamo.script.add(request -> {
            // The new window was written (used 1), response lost; the retry finds our id.
            throw refused(item(1, NOW.getEpochSecond(), "lastConsumeId", op(request)));
        });

        ConsumeResult result = repository.consume("u1", CHAT, 3, NOW);

        assertTrue(result.allowed());
        assertEquals(1, result.usage().used());
        assertEquals(2, dynamo.requests.size());   // before the fix: a third call counted it again (used 2)
    }

    @Test
    void anotherRequestsIdStillMeansFull() {
        dynamo.script.add(request -> {
            throw refused(item(3, OPEN_WINDOW_START, "lastConsumeId", "someone-else"));
        });

        ConsumeResult result = repository.consume("u1", CHAT, 3, NOW);

        assertFalse(result.allowed());
        assertEquals(3, result.usage().used());
    }

    @Test
    void retriedRefundGivesBackOnce() {
        Instant resetAt = Instant.ofEpochSecond(OPEN_WINDOW_START).plus(CHAT.window());
        dynamo.script.add(request -> {
            throw refused(item(2, OPEN_WINDOW_START, "lastRefundId", op(request)));
        });

        assertTrue(repository.refund("u1", CHAT, resetAt));
        assertEquals(1, dynamo.requests.size());
    }

    @Test
    void everyWriteCarriesAnOperationId() {
        dynamo.script.add(request -> UpdateItemResponse.builder()
                .attributes(item(1, OPEN_WINDOW_START, "lastConsumeId", op(request)))
                .build());

        repository.consume("u1", CHAT, 3, NOW);

        assertTrue(dynamo.requests.get(0).conditionExpression().contains("lastConsumeId <> :op"));
    }

    // --- helpers ------------------------------------------------------------------

    private static String op(UpdateItemRequest request) {
        return request.expressionAttributeValues().get(":op").s();
    }

    private static Map<String, AttributeValue> item(int used, long windowStart, String idAttribute, String id) {
        return Map.of(
                "used", AttributeValue.fromN(Integer.toString(used)),
                "windowStart", AttributeValue.fromN(Long.toString(windowStart)),
                idAttribute, AttributeValue.fromS(id));
    }

    private static ConditionalCheckFailedException refused(Map<String, AttributeValue> oldItem) {
        return (ConditionalCheckFailedException) ConditionalCheckFailedException.builder()
                .message("The conditional request failed")
                .item(oldItem)
                .build();
    }
}