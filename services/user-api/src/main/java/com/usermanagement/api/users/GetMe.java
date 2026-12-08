package com.usermanagement.api.users;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.http.HttpResponses;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.quotas.UsageView;
import java.util.LinkedHashMap;
import java.util.Map;

/** Who am I and what may I do: profile + tier + usage of metered features. The frontend calls it once after sign-in. */
public final class GetMe implements Endpoint {

    public record Response(String id, String email, String firstName, String lastName, Tier tier, int tutorialVersion,
                           Map<String, UsageView> usage) {

        public Response {
            usage = Map.copyOf(usage); // immutable copy (SpotBugs EI_EXPOSE_REP); JSON key order doesn't matter
        }
    }

    private final UserRepository users;
    private final Quotas quotas;

    public GetMe(UserRepository users, Quotas quotas) {
        this.users = users;
        this.quotas = quotas;
    }

    @Override
    public String routeKey() {
        return "GET /v1/users/me";
    }

    @Override
    public APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event) {
        User user = CurrentUser.require(event, users);

        // One entry per metered feature, e.g. "AI_CHAT": {used, limit, remaining, resetAt}
        Map<String, UsageView> usage = new LinkedHashMap<>();
        for (QuotaFeature feature : QuotaFeature.values()) {
            usage.put(feature.name(), UsageView.of(quotas.find(user, feature)));
        }

        return HttpResponses.ok(new Response(user.id(), user.email(), user.firstName(), user.lastName(),
                user.tier(), user.tutorialVersion(), usage));
    }
}
