package com.usermanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.usermanagement.api.http.Json;
import com.usermanagement.api.users.Tier;
import com.usermanagement.api.users.User;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.usermanagement.api.quotas.Quotas;
import java.time.Clock;

class ApiHandlerTest {

    private static final String USER_ID = "user-1";
    private static final String PRO_USER_ID = "user-pro";

    private ApiHandler handler;
    private Quotas quotas;

    @BeforeEach
    void setUp() {
        quotas = new Quotas(new InMemoryUsageRepository(), Clock.systemUTC());
        var users = new InMemoryUserRepository();
        users.insert(new User(USER_ID, "jane@example.com", "Jane", "Doe", Tier.FREE, 0));
        users.insert(new User(PRO_USER_ID, "pat@example.com", "Pat", "Pro", Tier.PRO, 0));
        handler = new ApiHandler(users, quotas);
    }

    // --- profile ---------------------------------------------------------------

    @Test
    void profileWithoutIdentityReturns401() {
        assertEquals(401, call("GET", "/v1/users/profile", null, null).getStatusCode());
    }

    @Test
    void getProfileReturnsUser() throws Exception {
        var response = call("GET", "/v1/users/profile", null, USER_ID);

        assertEquals(200, response.getStatusCode());
        assertEquals("jane@example.com", body(response).get("email").asText());
    }

    @Test
    void getProfileOfUnknownUserReturns404() throws Exception {
        var response = call("GET", "/v1/users/profile", null, "someone-else");

        assertEquals(404, response.getStatusCode());
        assertEquals("Users.NotFound", body(response).get("code").asText());
    }

    @Test
    void problemHasReadableTitleStableCodeAndRequestId() throws Exception {
        var problem = body(call("GET", "/v1/users/profile", null, "no-such-user"));

        assertEquals("User not found", problem.get("title").asText());
        assertEquals("Users.NotFound", problem.get("code").asText());
        assertEquals("test-request", problem.get("requestId").asText());   // set by the call() helper
    }

    @Test
    void updateProfileThenGetReturnsNewName() throws Exception {
        var put = call("PUT", "/v1/users/profile", """
                {"firstName":"Janet","lastName":"Doe"}""", USER_ID);
        assertEquals(204, put.getStatusCode());

        assertEquals("Janet", body(call("GET", "/v1/users/profile", null, USER_ID)).get("firstName").asText());
    }

    @Test
    void updateWithEmptyNamesReturnsAllFieldErrors() throws Exception {
        var response = call("PUT", "/v1/users/profile", """
                {"firstName":"","lastName":" "}""", USER_ID);

        assertEquals(400, response.getStatusCode());
        assertEquals(2, body(response).get("errors").size());
        assertEquals("firstName", body(response).get("errors").get(0).get("field").asText());
    }

    @Test
    void updateWithInvalidJsonReturns400() throws Exception {
        var response = call("PUT", "/v1/users/profile", "not json", USER_ID);

        assertEquals(400, response.getStatusCode());
        assertEquals("Request.InvalidJson", body(response).get("code").asText());
    }

    @Test
    void registerRouteNoLongerExists() throws Exception {
        var response = call("POST", "/v1/users/register", "{}", null);

        assertEquals(404, response.getStatusCode());
        assertEquals("Route.NotFound", body(response).get("code").asText());
    }

    // --- me + tiers ------------------------------------------------------------

    @Test
    void meReturnsTier() throws Exception {
        var response = call("GET", "/v1/users/me", null, USER_ID);

        assertEquals(200, response.getStatusCode());
        assertEquals("FREE", body(response).get("tier").asText());
    }

    @Test
    void freeUserGets403OnProEndpoint() throws Exception {
        var response = call("GET", "/v1/demo/pro", null, USER_ID);

        assertEquals(403, response.getStatusCode());
        assertEquals("Tier.Required", body(response).get("code").asText());
    }

    @Test
    void proUserGetsProEndpoint() throws Exception {
        var response = call("GET", "/v1/demo/pro", null, PRO_USER_ID);

        assertEquals(200, response.getStatusCode());
    }

    // --- tutorial --------------------------------------------------------------

    @Test
    void tutorialVersionStartsAtZero() throws Exception {
        assertEquals(0, body(call("GET", "/v1/users/me", null, USER_ID)).get("tutorialVersion").asInt());
    }

    @Test
    void tutorialVersionOnlyGoesUp() throws Exception {
        assertEquals(204, call("PUT", "/v1/users/me/tutorial", "{\"version\":2}", USER_ID).getStatusCode());
        assertEquals(204, call("PUT", "/v1/users/me/tutorial", "{\"version\":1}", USER_ID).getStatusCode());

        assertEquals(2, body(call("GET", "/v1/users/me", null, USER_ID)).get("tutorialVersion").asInt());
    }

    @Test
    void tutorialVersionBelowOneIsRejected() throws Exception {
        var response = call("PUT", "/v1/users/me/tutorial", "{\"version\":0}", USER_ID);

        assertEquals(400, response.getStatusCode());
        assertEquals("Validation.Failed", body(response).get("code").asText());
    }

    // --- CORS ------------------------------------------------------------------

    @Test
    void allowedOriginGetsCorsHeader() {
        var users = new InMemoryUserRepository();
        users.insert(new User(USER_ID, "jane@example.com", "Jane", "Doe", Tier.FREE, 0));
        var corsHandler = new ApiHandler(users, quotas, Set.of("http://localhost:5173"));

        var response = corsHandler.handleRequest(profileRequestWithOrigin("http://localhost:5173"), null);

        assertEquals("http://localhost:5173", response.getHeaders().get("Access-Control-Allow-Origin"));
        assertEquals("Origin", response.getHeaders().get("Vary"));
    }
    
    /** 6.4: per-user answers must never be cached, success and error alike. */
    @Test
    void everyResponseIsNoStore() {
        var users = new InMemoryUserRepository();
        users.insert(new User(USER_ID, "jane@example.com", "Jane", "Doe", Tier.FREE, 0));
        var corsHandler = new ApiHandler(users, quotas, Set.of("http://localhost:5173"));

        var ok = corsHandler.handleRequest(profileRequestWithOrigin("http://localhost:5173"), null);
        var notFound = new ApiHandler(new InMemoryUserRepository(), quotas, Set.of())
                .handleRequest(profileRequestWithOrigin("https://evil.example"), null);

        assertEquals(200, ok.getStatusCode());
        assertEquals("no-store", ok.getHeaders().get("Cache-Control"));
        assertEquals("http://localhost:5173", ok.getHeaders().get("Access-Control-Allow-Origin"));  // CORS kept
        assertEquals(404, notFound.getStatusCode());
        assertEquals("no-store", notFound.getHeaders().get("Cache-Control"));
    }

    @Test
    void unknownOriginGetsNoCorsHeader() {
        var corsHandler = new ApiHandler(new InMemoryUserRepository(), quotas, Set.of("http://localhost:5173"));

        var response = corsHandler.handleRequest(profileRequestWithOrigin("https://evil.example"), null);

        assertEquals(null, response.getHeaders().get("Access-Control-Allow-Origin"));
    }

    @Test
    void updateWithTooLongNameReturnsFieldError() throws Exception {
        String longName = "x".repeat(101);
        var response = call("PUT", "/v1/users/profile",
                "{\"firstName\":\"" + longName + "\",\"lastName\":\"Doe\"}", USER_ID);

        assertEquals(400, response.getStatusCode());
        var error = body(response).get("errors").get(0);
        assertEquals("firstName", error.get("field").asText());
        assertEquals("Validation.TooLong", error.get("code").asText());
    }
    
    // --- quotas (6.1) -------------------------------------------------------------

    @Test
    void meShowsUnusedQuota() throws Exception {
        var chat = body(call("GET", "/v1/users/me", null, USER_ID)).get("usage").get("AI_CHAT");

        assertEquals(0, chat.get("used").asInt());
        assertEquals(3, chat.get("limit").asInt());
        assertEquals(3, chat.get("remaining").asInt());
        assertEquals(null, chat.get("resetAt"));   // never used: no window yet
    }

    @Test
    void meShowsTheProLimitForProUsers() throws Exception {
        var chat = body(call("GET", "/v1/users/me", null, PRO_USER_ID)).get("usage").get("AI_CHAT");

        assertEquals(100, chat.get("limit").asInt());
    }

    @Test
    void demoQuotaRouteIsGone() throws Exception {   // 6.3b: replaced by POST /v1/ai/chat (ChatHandler)
        assertEquals(404, call("POST", "/v1/demo/quota", null, USER_ID).getStatusCode());
    }



    // --- helpers ---------------------------------------------------------------

    private APIGatewayProxyResponseEvent call(String method, String resource, String body, String userId) {
        var context = new APIGatewayProxyRequestEvent.ProxyRequestContext();
        context.setRequestId("test-request");
        if (userId != null) {
            context.setAuthorizer(Map.<String, Object>of("claims", Map.of("sub", userId)));
        }
        var event = new APIGatewayProxyRequestEvent()
                .withHttpMethod(method)
                .withResource(resource)
                .withBody(body)
                .withRequestContext(context);
        return handler.handleRequest(event, null);
    }

    private static APIGatewayProxyRequestEvent profileRequestWithOrigin(String origin) {
        var context = new APIGatewayProxyRequestEvent.ProxyRequestContext();
        context.setRequestId("test-request");
        context.setAuthorizer(Map.<String, Object>of("claims", Map.of("sub", USER_ID)));
        return new APIGatewayProxyRequestEvent()
                .withHttpMethod("GET")
                .withResource("/v1/users/profile")
                .withHeaders(Map.of("origin", origin))   // lower-case on purpose
                .withRequestContext(context);
    }

    private static JsonNode body(APIGatewayProxyResponseEvent response) throws Exception {
        return Json.MAPPER.readTree(response.getBody());
    }
}
