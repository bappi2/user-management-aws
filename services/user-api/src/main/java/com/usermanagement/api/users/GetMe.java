package com.usermanagement.api.users;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.http.HttpResponses;

/** Who am I and what may I do: profile + tier. The frontend calls it once after sign-in. */
public final class GetMe implements Endpoint {

    public record Response(String id, String email, String firstName, String lastName, Tier tier, int tutorialVersion) {}


    private final UserRepository users;

    public GetMe(UserRepository users) {
        this.users = users;
    }

    @Override
    public String routeKey() {
        return "GET /v1/users/me";
    }

    @Override
    public APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event) {
        User user = CurrentUser.require(event, users);

        return HttpResponses.ok(new Response(user.id(), user.email(), user.firstName(), user.lastName(),
                user.tier(), user.tutorialVersion()));
    }
}
