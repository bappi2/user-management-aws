package com.usermanagement.api.ai;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.http.ApiException;
import com.usermanagement.api.http.HttpResponses;
import com.usermanagement.api.http.Json;
import com.usermanagement.api.http.Validation;
import com.usermanagement.api.quotas.UsageView;
import com.usermanagement.api.users.CurrentUser;
import com.usermanagement.api.users.User;
import com.usermanagement.api.users.UserRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * POST /v1/ai/chat (6.2 design, contract). The browser sends the whole conversation as text; the server is
 * stateless and re-runs tools when needed. Validate first (cheap), then load the user, then ChatService
 * (which counts the question before calling the model).
 */
public final class AskAssistant implements Endpoint {

    static final int MAX_MESSAGES = 20;
    static final int MAX_MESSAGE_CHARS = 2_000;
    static final int MAX_TOTAL_CHARS = 20_000;

    public record Message(String role, String content) {}

    public record Request(List<Message> messages) {
        public Request {
            messages = messages == null ? null : List.copyOf(messages); // a null element → 400 Request.InvalidJson
        }
    }

    public record Response(String reply, List<String> toolsUsed, UsageView quota) {
        public Response {
            toolsUsed = List.copyOf(toolsUsed);
        }
    }

    private final UserRepository users;
    private final ChatService chat;
    private final AiSwitch aiSwitch;

    public AskAssistant(UserRepository users, ChatService chat, AiSwitch aiSwitch) {
        this.users = users;
        this.chat = chat;
        this.aiSwitch = aiSwitch;
    }

    @Override
    public String routeKey() {
        return "POST /v1/ai/chat";
    }

    @Override
    public APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event) {
        Request request = Json.read(event.getBody(), Request.class);
        List<AiMessage> conversation = validate(request);
        User user = CurrentUser.require(event, users);
        if (!aiSwitch.enabled()) {
            throw ApiException.aiDisabled();   // 6.4c kill switch: before the quota, guardrail and model
        }

        long start = System.nanoTime();
        ChatReply reply;
        try {
            reply = chat.chat(user, conversation);
        } catch (ApiException e) {
            log("WARN", event, failureLog(user, request, e, start));   // 429 Quota.Exceeded, 503 Ai.Unavailable
            throw e;
        }
        log("INFO", event, successLog(user, request, reply, start));
        return HttpResponses.ok(new Response(reply.reply(), reply.toolsUsed(), UsageView.of(reply.quota())));
    }

    /**
     * Contract rules: 1–20 messages, user/assistant alternating starting AND ending with user, each 1–2,000
     * characters, all together ≤ 20,000. The gateway model checks the shape; this is the authoritative check.
     */
    static List<AiMessage> validate(Request request) {
        List<Message> messages = request.messages() == null ? List.of() : request.messages();
        new Validation()
                .rule(!messages.isEmpty(), "messages", "Validation.Required", "Messages must not be empty")
                .rule(messages.size() <= MAX_MESSAGES, "messages", "Validation.TooMany",
                        "At most " + MAX_MESSAGES + " messages per question")
                .throwIfInvalid();   // stop here: no per-message errors for 500 messages

        var validation = new Validation();
        int total = 0;
        for (int i = 0; i < messages.size(); i++) {
            Message message = messages.get(i);
            String field = "messages[" + i + "]";
            String expected = i % 2 == 0 ? "user" : "assistant";
            boolean knownRole = "user".equals(message.role()) || "assistant".equals(message.role());
            validation
                    .rule(knownRole, field + ".role", "Validation.InvalidValue", "Role must be user or assistant")
                    .rule(!knownRole || expected.equals(message.role()), field + ".role", "Validation.RoleOrder",
                            "Messages must alternate user, assistant, user… starting with user")
                    .notBlank(field + ".content", "Message", message.content())
                    .maxLength(field + ".content", "Message", message.content(), MAX_MESSAGE_CHARS);
            total += message.content() == null ? 0 : message.content().length();
        }
        validation
                .rule(messages.size() % 2 == 1, "messages", "Validation.RoleOrder",
                        "The last message must be from the user")
                .rule(total <= MAX_TOTAL_CHARS, "messages", "Validation.TooLong",
                        "All messages together must be at most " + MAX_TOTAL_CHARS + " characters")
                .throwIfInvalid();

        List<AiMessage> conversation = new ArrayList<>();
        for (Message message : messages) {
            String text = message.content().strip();
            conversation.add("user".equals(message.role()) ? AiMessage.user(text) : AiMessage.assistant(text));
        }
        return conversation;
    }

    /** Cost + behaviour measurement. NEVER the message text (6.2 design, data rules): only sizes and counts. */
    private static Map<String, Object> successLog(User user, Request request, ChatReply reply, long start) {
        Map<String, Object> log = baseLog(user, request, start);
        log.put("outcome", "answered");
        log.put("modelCalls", reply.modelCalls());
        log.put("inputTokens", reply.tokens().inputTokens());
        log.put("outputTokens", reply.tokens().outputTokens());
        log.put("stopReason", reply.stopReason().name());
        log.put("toolsUsed", reply.toolsUsed());
        log.put("toolErrors", reply.toolErrors());
        log.put("replyChars", reply.reply().length());
        log.put("quotaUsed", reply.quota().used());
        log.put("guardrail", guardLog(reply.guard()));
        return log;
    }

    /** 6.2f measurement on beta: cost (text units), latency and which filter blocked. Never the text. */
    private static Object guardLog(GuardReport guard) {
        if (!guard.enabled()) {
            return "off";
        }
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("checks", guard.checks());
        log.put("textUnits", guard.textUnits());
        log.put("latencyMs", guard.latencyMs());
        if (guard.blockedBy() != null) {
            log.put("blockedBy", guard.blockedBy().name());
            log.put("filters", guard.filters());
        }
        return log;
    }

    private static Map<String, Object> failureLog(User user, Request request, ApiException e, long start) {
        Map<String, Object> log = baseLog(user, request, start);
        log.put("outcome", "failed");
        log.put("status", e.status());
        return log;
    }

    private static Map<String, Object> baseLog(User user, Request request, long start) {
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("event", "ai.chat");
        log.put("userId", user.id());
        log.put("tier", user.tier().name());
        log.put("messages", request.messages().size());
        log.put("chars", request.messages().stream().mapToInt(m -> m.content().length()).sum());
        log.put("latencyMs", (System.nanoTime() - start) / 1_000_000);
        return log;
    }

    /**
     * 6.4b: written to STDOUT as one raw JSON line, NOT via LambdaLogger: with the JSON log format LambdaLogger
     * stores our JSON as an escaped string inside "message", which CloudWatch metric filters can't read
     * ({@code $.inputTokens} would never match). Stdout lines are stored as they are (checked on beta: the priming
     * lines). So we add what the wrapper used to add: level and the API Gateway requestId.
     */
    private static void log(String level, APIGatewayProxyRequestEvent event, Map<String, Object> fields) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("level", level);
        line.put("requestId", event.getRequestContext() == null ? null : event.getRequestContext().getRequestId());
        line.putAll(fields);
        System.out.println(Json.write(line));
    }
}