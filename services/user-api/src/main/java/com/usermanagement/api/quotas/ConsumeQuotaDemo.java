package com.usermanagement.api.quotas;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.http.HttpResponses;
import com.usermanagement.api.users.CurrentUser;
import com.usermanagement.api.users.User;
import com.usermanagement.api.users.UserRepository;

/**
 * Demo of a metered endpoint: each call uses one AI_CHAT use (FREE 3 per 7 days), then 429 Quota.Exceeded.
 * Copy this shape for real metered features; the AI chat (6.2) replaces this demo.
 */
public final class ConsumeQuotaDemo implements Endpoint {

    public record Response(String message, UsageView usage) {}

    private final UserRepository users;
    private final Quotas quotas;

    public ConsumeQuotaDemo(UserRepository users, Quotas quotas) {
        this.users = users;
        this.quotas = quotas;
    }

    @Override
    public String routeKey() {
        return "POST /v1/demo/quota";
    }

    @Override
    public APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event) {
        User user = CurrentUser.require(event, users);
        Usage usage = quotas.consume(user, QuotaFeature.AI_CHAT); // throws 429 when used up

        // A real feature does its expensive work here and calls quotas.refund(user, usage) if that work fails
        return HttpResponses.ok(new Response("Used " + usage.used() + " of " + usage.limit(), UsageView.of(usage)));
    }
}
