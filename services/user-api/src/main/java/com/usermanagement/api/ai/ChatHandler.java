package com.usermanagement.api.ai;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.usermanagement.api.ApiHandler;
import com.usermanagement.api.AwsClients;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.ai.tools.GetMyProfileTool;
import com.usermanagement.api.ai.tools.GetMyUsageTool;
import com.usermanagement.api.ai.tools.ProDemoTool;
import com.usermanagement.api.quotas.DynamoDbUsageRepository;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.users.DynamoDbUserRepository;
import com.usermanagement.api.users.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.crac.Core;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Lambda entry point of the assistant (own function: 60 s timeout, the only one allowed to call Bedrock).
 * Same JAR, same routing/CORS/errors as ApiHandler; only the endpoints differ.
 */
public final class ChatHandler extends ApiHandler {

    /** Called by the Lambda runtime once per cold start. Settings come from the stage config (environments.ts). */
    public ChatHandler() {
        this(AwsClients.dynamoDb(), AwsClients.bedrockRuntime(), AwsClients.requireEnv("TABLE_NAME"));
        Core.getGlobalContext().register(this);
    }

    /** One Bedrock client for the model AND the guardrail (same service, same timeouts). */
    private ChatHandler(DynamoDbClient dynamo, BedrockRuntimeClient bedrock, String tableName) {
        this(new DynamoDbUserRepository(dynamo, tableName),
                new Quotas(new DynamoDbUsageRepository(dynamo, tableName), Clock.systemUTC()),
                new BedrockConverseAiClient(bedrock, AwsClients.requireEnv("AI_MODEL")),
                contentGuard(bedrock),
                new DynamoDbAiSwitch(dynamo, tableName, Clock.systemUTC(), Duration.ofSeconds(60)),
                new ChatSettings(
                        intEnv("AI_MAX_TOOL_ROUNDS"),
                        Duration.ofSeconds(intEnv("AI_TIME_BUDGET_SECONDS")),
                        intEnv("AI_MAX_TOKENS")),
                intEnv("AI_MAX_TOOL_OUTPUT_BYTES"),
                Clock.systemUTC(),
                parseOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    /** Tests: FakeAiClient, FakeContentGuard, in-memory repositories, a fixed clock. */
    public ChatHandler(UserRepository users, Quotas quotas, AiClient ai, ContentGuard guard, AiSwitch aiSwitch,
                       ChatSettings settings, int maxToolOutputBytes, Clock clock, Set<String> allowedOrigins) {
        super(endpoints(users, quotas, ai, guard, aiSwitch, settings, maxToolOutputBytes, clock), allowedOrigins);
    }

    /**
     * 6.2f: {@code ai.guardrail: true} in environments.ts → CDK sets AI_GUARDRAIL_ID + AI_GUARDRAIL_VERSION →
     * Bedrock Guardrails. Not set → OFF (no check, no cost).
     */
    private static ContentGuard contentGuard(BedrockRuntimeClient bedrock) {
        String id = System.getenv("AI_GUARDRAIL_ID");
        if (id == null || id.isBlank()) {
            return ContentGuard.OFF;
        }
        return new BedrockContentGuard(bedrock, id, AwsClients.requireEnv("AI_GUARDRAIL_VERSION"));
    }

    private static List<Endpoint> endpoints(UserRepository users, Quotas quotas, AiClient ai, ContentGuard guard,
                                            AiSwitch aiSwitch, ChatSettings settings, int maxToolOutputBytes,
                                            Clock clock) {
        // The assistant's tools (≈ the endpoint list): a new project adds its own here.
        ToolRegistry tools = new ToolRegistry(List.of(
                new GetMyProfileTool(),
                new GetMyUsageTool(quotas),
                new ProDemoTool()), maxToolOutputBytes);
        ChatService chat = new ChatService(ai, guard, tools, quotas, settings, clock);
        // same registry → panel = model's tool list
        return List.of(
                new AskAssistant(users, chat, aiSwitch),
                new GetAssistantCapabilities(users, tools, quotas));   
    }

    /**
     * Read-only priming: a valid body for an unknown user → validation + GetItem + 404. No quota is counted and
     * the model is never called (that would cost money on every snapshot).
     */
    @Override
    protected APIGatewayProxyRequestEvent primingRequest() {
        return primingRequest("POST", "/v1/ai/chat", """
                {"messages":[{"role":"user","content":"priming"}]}""");
    }

    private static int intEnv(String name) {
        String value = AwsClients.requireEnv(name);
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Environment variable " + name + " must be a whole number: " + value, e);
        }
    }
}