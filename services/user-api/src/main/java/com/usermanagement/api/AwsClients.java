package com.usermanagement.api;

import java.time.Duration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/** Builds AWS SDK clients once per Lambda environment (cold start), reused by every invocation. */
public final class AwsClients {

    /** Whole Bedrock call incl. the retry: stays under API Gateway's 29 s limit (6.2 design). */
    private static final Duration BEDROCK_CALL_TIMEOUT = Duration.ofSeconds(25);

    private AwsClients() {}

    public static DynamoDbClient dynamoDb() {
        return DynamoDbClient.builder()
                .region(Region.of(System.getenv("AWS_REGION")))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .httpClient(UrlConnectionHttpClient.builder().build())
                .overrideConfiguration(config -> config
                        .apiCallTimeout(Duration.ofSeconds(3))
                        .apiCallAttemptTimeout(Duration.ofSeconds(1)))
                .build();
    }

    /**
     * Bedrock Runtime (Converse). A model call takes seconds, not milliseconds: the socket waits up to the call
     * timeout, and only ONE retry (2 attempts) so a throttled call fails fast into 503 Ai.Unavailable.
     */
    public static BedrockRuntimeClient bedrockRuntime() {
        return BedrockRuntimeClient.builder()
                .region(Region.of(System.getenv("AWS_REGION")))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .httpClient(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(2))
                        .socketTimeout(BEDROCK_CALL_TIMEOUT)
                        .build())
                .overrideConfiguration(config -> config
                        .apiCallTimeout(BEDROCK_CALL_TIMEOUT)
                        .retryStrategy(retry -> retry.maxAttempts(2)))
                .build();
    }

    public static String requireEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing environment variable " + name);
        }
        return value;
    }
}