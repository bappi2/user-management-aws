package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.usermanagement.api.ai.AiMessage;
import com.usermanagement.api.ai.BedrockConverseAiClient;
import com.usermanagement.api.ai.ChatReply;
import com.usermanagement.api.ai.ChatService;
import com.usermanagement.api.ai.ChatSettings;
import com.usermanagement.api.ai.ContentGuard;
import com.usermanagement.api.ai.ToolRegistry;
import com.usermanagement.api.ai.tools.GetMyProfileTool;
import com.usermanagement.api.ai.tools.GetMyUsageTool;
import com.usermanagement.api.ai.tools.ProDemoTool;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * The whole agent loop against real Bedrock (a few model calls per question, well under a cent). The data is fake
 * (in-memory quotas, a made-up FREE user). SKIPPED unless BEDROCK_LIVE=1:
 * BEDROCK_LIVE=1 AWS_REGION=us-west-2 mvn test -Dtest=ChatServiceLiveTest
 * Optional BEDROCK_MODEL=us.amazon.nova-micro-v1:0: the seed of the model comparison.
 */
@EnabledIfEnvironmentVariable(named = "BEDROCK_LIVE", matches = "1")
class ChatServiceLiveTest {

    private static final String MODEL = System.getenv().getOrDefault("BEDROCK_MODEL",
            "us.anthropic.claude-haiku-4-5-20251001-v1:0");

    @ParameterizedTest
    @ValueSource(strings = {
        "How many questions do I have left, and which plan am I on?",
        "Give me my PRO insight.",
        "What is the capital of France?"
    })
    void ask(String question) {
        User fay = new User("live-1", "fay@example.com", "Fay", "Free", Tier.FREE, 0);
        Quotas quotas = new Quotas(new InMemoryUsageRepository(), Clock.systemUTC());
        ToolRegistry tools = new ToolRegistry(
                List.of(new GetMyProfileTool(), new GetMyUsageTool(quotas), new ProDemoTool()), 8192);
        ChatService chat = new ChatService(new BedrockConverseAiClient(AwsClients.bedrockRuntime(), MODEL),
                ContentGuard.OFF, tools, quotas, ChatSettings.DEFAULTS, Clock.systemUTC());

        long start = System.currentTimeMillis();
        ChatReply reply = chat.chat(fay, List.of(AiMessage.user(question)));

        System.out.printf("%n[%s] Q: %s%nA: %s%n   tools=%s errors=%s calls=%d tokens=%s stop=%s %d ms%n", MODEL,
                question, reply.reply(), reply.toolsUsed(), reply.toolErrors(), reply.modelCalls(), reply.tokens(),
                reply.stopReason(), System.currentTimeMillis() - start);
        assertFalse(reply.reply().isBlank());
    }
}