package com.usermanagement.api;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.amazonaws.services.lambda.runtime.logging.LogLevel;
import com.usermanagement.api.http.ApiException;
import com.usermanagement.api.http.HttpResponses;
import com.usermanagement.api.http.Json;
import com.usermanagement.api.quotas.DynamoDbUsageRepository;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.users.DynamoDbUserRepository;
import com.usermanagement.api.users.GetMe;
import com.usermanagement.api.users.GetProDemo;
import com.usermanagement.api.users.GetUserProfile;
import com.usermanagement.api.users.UpdateTutorialProgress;
import com.usermanagement.api.users.UpdateUserProfile;
import com.usermanagement.api.users.UserRepository;
import java.time.Clock;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.crac.Core;
import org.crac.Resource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Lambda entry point. Evently: endpoint mapping (MapEndpoints) + global exception handler.
 * Also the base of {@link com.usermanagement.api.ai.ChatHandler}: same routing, CORS and errors, other endpoints.
 */
public class ApiHandler implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent>, Resource {

    private final Map<String, Endpoint> routes;
    private final Set<String> allowedOrigins;

    /** Called by the Lambda runtime once per cold start. */
    public ApiHandler() {
        this(AwsClients.dynamoDb(), AwsClients.requireEnv("TABLE_NAME"));
        Core.getGlobalContext().register(this);
    }

    /** One DynamoDB client shared by both repositories (one connection pool, faster cold start). */
    private ApiHandler(DynamoDbClient dynamo, String tableName) {
        this(new DynamoDbUserRepository(dynamo, tableName),
                new Quotas(new DynamoDbUsageRepository(dynamo, tableName), Clock.systemUTC()),
                parseOrigins(System.getenv("ALLOWED_ORIGINS")));
    }

    /** Tests: no CORS origins. */
    public ApiHandler(UserRepository users, Quotas quotas) {
        this(users, quotas, Set.of());
    }

    ApiHandler(UserRepository users, Quotas quotas, Set<String> allowedOrigins) {
        this(List.of(
                new GetUserProfile(users),
                new UpdateUserProfile(users),
                new GetMe(users, quotas),
                new GetProDemo(users),
                new UpdateTutorialProgress(users)), allowedOrigins);
    }

    /** For handlers with other endpoints (ChatHandler): same routing, CORS and error handling. */
    protected ApiHandler(List<Endpoint> endpoints, Set<String> allowedOrigins) {
        this.routes = endpoints.stream()
                .collect(Collectors.toUnmodifiableMap(Endpoint::routeKey, endpoint -> endpoint));
        this.allowedOrigins = Set.copyOf(allowedOrigins);
    }

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent event, Context context) {
                return withCors(event, noStore(route(event, context)));
    }

    /**
     * 6.4: API answers are per user (profile, usage, chat): no browser, proxy or CDN may keep a copy. Every
     * response passes here, errors included; gateway errors get the same header from CDK (gatewayProblem).
     */
    private static APIGatewayProxyResponseEvent noStore(APIGatewayProxyResponseEvent response) {
        var headers = new HashMap<String, String>();
        if (response.getHeaders() != null) {
            headers.putAll(response.getHeaders());   // copy: HttpResponses uses immutable Map.of
        }
        headers.put("Cache-Control", "no-store");
        response.setHeaders(headers);
        return response;
    }

    private APIGatewayProxyResponseEvent route(APIGatewayProxyRequestEvent event, Context context) {
        String routeKey = event.getHttpMethod() + " " + event.getResource();
        String requestId = event.getRequestContext() != null ? event.getRequestContext().getRequestId() : null;
        log(context, LogLevel.INFO, Json.write(Map.of("routeKey", routeKey, "requestId", String.valueOf(requestId))));

        Endpoint endpoint = routes.get(routeKey);
        if (endpoint == null) {
            return HttpResponses.problem(
                    ApiException.notFound("Route.NotFound", "Route not found", "No handler for " + routeKey), requestId);
        }

        try {
            return endpoint.handle(event);
        } catch (ApiException e) {
            return HttpResponses.problem(e, requestId);
        } catch (RuntimeException e) {
            var trace = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(trace));
            log(context, LogLevel.ERROR, "Unhandled error for " + routeKey + "\n" + trace);

            return HttpResponses.problem(ApiException.serverError(), requestId);
        }
    }

    /** SnapStart: runs once before the snapshot. Exercise the hot path so its classes are in the snapshot. */
    @Override
    public void beforeCheckpoint(org.crac.Context<? extends Resource> crac) {
        handleRequest(primingRequest(), null);
    }

    /**
     * The request replayed by {@link #beforeCheckpoint}. MUST be read-only: it may run several times.
     * Unknown user → GetItem + 404, nothing is written.
     */
    protected APIGatewayProxyRequestEvent primingRequest() {
        return primingRequest("GET", "/v1/users/profile", null);
    }

    protected static APIGatewayProxyRequestEvent primingRequest(String method, String resource, String body) {
        var priming = new APIGatewayProxyRequestEvent.ProxyRequestContext();
        priming.setRequestId("snapstart-priming");
        priming.setAuthorizer(Map.<String, Object>of("claims", Map.of("sub", "snapstart-priming")));
        return new APIGatewayProxyRequestEvent()
                .withHttpMethod(method)
                .withResource(resource)
                .withBody(body)
                .withRequestContext(priming);
    }

    @Override
    public void afterRestore(org.crac.Context<? extends Resource> crac) {
        // nothing to refresh: SDK reconnects, credentials provider refreshes itself
    }

    private static void log(Context context, LogLevel level, String message) {
        if (context != null) {
            context.getLogger().log(message, level);
        } else {
            System.out.println(message);
        }
    }

    /** Echo the Origin back only if it is allowed for this stage. */
    private APIGatewayProxyResponseEvent withCors(APIGatewayProxyRequestEvent event, APIGatewayProxyResponseEvent response) {
        String origin = header(event, "Origin");
        if (origin != null && allowedOrigins.contains(origin)) {
            var headers = new HashMap<String, String>();
            if (response.getHeaders() != null) {
                headers.putAll(response.getHeaders());
            }
            headers.put("Access-Control-Allow-Origin", origin);
            headers.put("Vary", "Origin");
            response.setHeaders(headers);
        }
        return response;
    }

    /** HTTP header names are case-insensitive; API Gateway keeps the client's casing. */
    private static String header(APIGatewayProxyRequestEvent event, String name) {
        if (event.getHeaders() == null) {
            return null;
        }
        return event.getHeaders().entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    /** ALLOWED_ORIGINS="http://localhost:5173,https://xyz.cloudfront.net" → set (empty if unset). */
    protected static Set<String> parseOrigins(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}