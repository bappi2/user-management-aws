package com.usermanagement.api.quotas;

import com.usermanagement.api.users.DynamoDbUserRepository;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * AP7–AP9 on the single table. Every write is one conditional UpdateItem (atomic), never read-then-write,
 * so two requests at the same moment can't both take the last use.
 *
 * <p>Idempotent against SDK retries: when DynamoDB applied a write but the response was lost (timeout), the SDK
 * sends the same request again. Each consume/refund therefore writes a fresh operation id ({@code lastConsumeId} /
 * {@code lastRefundId}) and its condition refuses an id that is already there; if the condition fails and the old
 * item carries OUR id, the first attempt went through and we report success instead of counting twice.
 */
public final class DynamoDbUsageRepository implements UsageRepository {

    private final DynamoDbClient dynamo;
    private final String tableName;

    public DynamoDbUsageRepository(DynamoDbClient dynamo, String tableName) {
        this.dynamo = dynamo;
        this.tableName = tableName;
    }

    @Override
    public ConsumeResult consume(String userId, QuotaFeature feature, int limit, Instant now) {
        if (limit < 1) {
            return new ConsumeResult(false, new Usage(feature, 0, limit, null)); // nothing allowed for this tier
        }
        String operationId = UUID.randomUUID().toString(); // same id for every SDK retry of this consume
        // Step 4 of AP7: if another request starts the window between our two writes, try once more
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<ConsumeResult> inOpenWindow = countInOpenWindow(userId, feature, limit, now, operationId);
            if (inOpenWindow.isPresent()) {
                return inOpenWindow.get();
            }
            if (startNewWindow(userId, feature, now, operationId)) {
                Instant resetAt = Instant.ofEpochSecond(now.getEpochSecond()).plus(feature.window()); // same precision as stored
                return new ConsumeResult(true, new Usage(feature, 1, limit, resetAt));
            }
        }
        throw new IllegalStateException("Usage " + feature + " for " + userId + " changed twice during consume");
    }

    /** AP7 steps 1–2. Empty = no open window (no item or expired): the caller starts a new one. */
    private Optional<ConsumeResult> countInOpenWindow(String userId, QuotaFeature feature, int limit, Instant now,
                                                      String operationId) {
        try {
            UpdateItemResponse response = dynamo.updateItem(request -> request
                    .tableName(tableName)
                    .key(key(userId, feature))
                    .updateExpression("SET used = used + :one, updatedAt = :now, lastConsumeId = :op")
                    .conditionExpression("windowStart > :cutoff AND used < :limit "
                            + "AND (attribute_not_exists(lastConsumeId) OR lastConsumeId <> :op)")
                    .expressionAttributeValues(Map.of(
                            ":one", n(1),
                            ":now", AttributeValue.fromS(now.toString()),
                            ":cutoff", n(cutoff(feature, now)),
                            ":limit", n(limit),
                            ":op", AttributeValue.fromS(operationId)))
                    .returnValues(ReturnValue.ALL_NEW)
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
            return Optional.of(new ConsumeResult(true, usage(feature, response.attributes(), limit)));
        } catch (ConditionalCheckFailedException e) {
            // Why did it fail? The old item tells us without a second read.
            boolean hasItem = e.hasItem() && !e.item().isEmpty();
            if (hasItem && carries(e.item(), "lastConsumeId", operationId)) {
                return Optional.of(new ConsumeResult(true, usage(feature, e.item(), limit))); // SDK retry: already counted
            }
            if (hasItem && epoch(e.item(), "windowStart") > cutoff(feature, now)) {
                return Optional.of(new ConsumeResult(false, usage(feature, e.item(), limit))); // open window, full
            }
            return Optional.empty(); // no item, or window expired
        }
    }

    /** AP7 step 3. false = another request started a window a moment ago (caller retries step 1). */
    private boolean startNewWindow(String userId, QuotaFeature feature, Instant now, String operationId) {
        long start = now.getEpochSecond();
        try {
            dynamo.updateItem(request -> request
                    .tableName(tableName)
                    .key(key(userId, feature))
                    .updateExpression("SET used = :one, windowStart = :start, expiresAt = :expires, feature = :feature, "
                            + "#type = :type, createdAt = if_not_exists(createdAt, :now), updatedAt = :now, "
                            + "lastConsumeId = :op")
                    .conditionExpression("attribute_not_exists(pk) OR windowStart <= :cutoff")
                    .expressionAttributeNames(Map.of("#type", "type")) // "type" is a DynamoDB reserved word
                    .expressionAttributeValues(Map.of(
                            ":one", n(1),
                            ":start", n(start),
                            ":expires", n(start + feature.window().toSeconds()),
                            ":feature", AttributeValue.fromS(feature.name()),
                            ":type", AttributeValue.fromS("Usage"),
                            ":now", AttributeValue.fromS(now.toString()),
                            ":cutoff", n(cutoff(feature, now)),
                            ":op", AttributeValue.fromS(operationId)))
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
            return true;
        } catch (ConditionalCheckFailedException e) {
            // Our own earlier attempt (SDK retry) started this window → done. Otherwise another request did.
            return e.hasItem() && carries(e.item(), "lastConsumeId", operationId);
        }
    }

    @Override
    public boolean refund(String userId, QuotaFeature feature, Instant resetAt) {
        long windowStart = resetAt.minus(feature.window()).getEpochSecond();
        String operationId = UUID.randomUUID().toString(); // same id for every SDK retry of this refund
        try {
            dynamo.updateItem(request -> request
                    .tableName(tableName)
                    .key(key(userId, feature))
                    .updateExpression("SET used = used - :one, updatedAt = :now, lastRefundId = :op")
                    .conditionExpression("used > :zero AND windowStart = :start "
                            + "AND (attribute_not_exists(lastRefundId) OR lastRefundId <> :op)")
                    .expressionAttributeValues(Map.of(
                            ":one", n(1),
                            ":zero", n(0),
                            ":start", n(windowStart),
                            ":now", AttributeValue.fromS(Instant.now().toString()),
                            ":op", AttributeValue.fromS(operationId)))
                    .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD));
            return true;
        } catch (ConditionalCheckFailedException e) {
            if (e.hasItem() && carries(e.item(), "lastRefundId", operationId)) {
                return true; // SDK retry: the first attempt already gave it back
            }
            return false; // nothing to give back (already 0, or a new window started): a refund is best effort
        }
    }

    @Override
    public Usage find(String userId, QuotaFeature feature, int limit, Instant now) {
        GetItemResponse response = dynamo.getItem(request -> request
                .tableName(tableName)
                .key(key(userId, feature))
                .consistentRead(true));
        Map<String, AttributeValue> item = response.item();
        if (!response.hasItem() || item.isEmpty() || epoch(item, "windowStart") <= cutoff(feature, now)) {
            return new Usage(feature, 0, limit, null); // never used, or the window is over (TTL may not have run yet)
        }
        return usage(feature, item, limit);
    }

    private static Usage usage(QuotaFeature feature, Map<String, AttributeValue> item, int limit) {
        Instant resetAt = Instant.ofEpochSecond(epoch(item, "windowStart")).plus(feature.window());
        return new Usage(feature, (int) epoch(item, "used"), limit, resetAt);
    }

    /** true if the item's {@code attribute} holds this operation id (our own earlier attempt was applied). */
    private static boolean carries(Map<String, AttributeValue> item, String attribute, String operationId) {
        AttributeValue value = item.get(attribute);
        return value != null && operationId.equals(value.s());
    }

    /** A window that started at or before this second has expired. */
    private static long cutoff(QuotaFeature feature, Instant now) {
        return now.minus(feature.window()).getEpochSecond();
    }

    private static Map<String, AttributeValue> key(String userId, QuotaFeature feature) {
        return Map.of(
                "pk", AttributeValue.fromS(DynamoDbUserRepository.userPk(userId)),
                "sk", AttributeValue.fromS("USAGE#" + feature.name()));
    }

    private static long epoch(Map<String, AttributeValue> item, String name) {
        return Long.parseLong(item.get(name).n());
    }

    private static AttributeValue n(long value) {
        return AttributeValue.fromN(Long.toString(value));
    }
}