package com.usermanagement.api.ai;

import com.usermanagement.api.http.Json;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;

/**
 * AiSwitch read from the item {@code CONFIG#AI / SWITCH} (docs/dynamodb.md AP10), at most once per
 * {@code cacheTtl} per Lambda instance: after a {@code put-item} every instance follows within a minute, no deploy.
 *
 * <ul>
 *   <li>no item → ON (the normal state: nothing to create at deploy time)</li>
 *   <li>{@code enabled} BOOL true → on, false → off</li>
 *   <li>anything else (a typo, the string "false") → OFF + WARN: a human tried to change something, the cheap
 *       side wins</li>
 *   <li>DynamoDB error → keep the last value (ON if never read) + WARN: an AWS hiccup must not take the feature
 *       down; retried after {@code cacheTtl}, not on every request</li>
 * </ul>
 */
public final class DynamoDbAiSwitch implements AiSwitch {

    static final String PK = "CONFIG#AI";
    static final String SK = "SWITCH";

    private final DynamoDbClient dynamo;
    private final String tableName;
    private final Clock clock;
    private final Duration cacheTtl;

    private boolean cachedValue = true;
    private Instant readAt;   // null = never read

    public DynamoDbAiSwitch(DynamoDbClient dynamo, String tableName, Clock clock, Duration cacheTtl) {
        this.dynamo = dynamo;
        this.tableName = tableName;
        this.clock = clock;
        this.cacheTtl = cacheTtl;
    }

    @Override
    public boolean enabled() {
        Instant now = clock.instant();
        if (readAt == null || !now.isBefore(readAt.plus(cacheTtl))) {
            cachedValue = read();
            readAt = now;
        }
        return cachedValue;
    }

    private boolean read() {
        GetItemResponse response;
        try {
            // Eventually consistent: half the read cost, and the 60 s cache delays a change more than that anyway
            response = dynamo.getItem(request -> request
                    .tableName(tableName)
                    .key(Map.of("pk", AttributeValue.fromS(PK), "sk", AttributeValue.fromS(SK))));
        } catch (SdkException e) {
            warn("read failed, keeping " + cachedValue + ": " + e.getClass().getSimpleName());
            return cachedValue;
        }
        if (!response.hasItem() || response.item().isEmpty()) {
            return true;
        }
        AttributeValue enabled = response.item().get("enabled");
        if (enabled == null || enabled.bool() == null) {
            warn("'enabled' is missing or not a BOOL (use {\"BOOL\":false}), treated as false");
            return false;
        }
        return enabled.bool();
    }

    private void warn(String message) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("level", "WARN");
        line.put("event", "ai.switch");
        line.put("message", message);
        System.out.println(Json.write(line));
    }
}