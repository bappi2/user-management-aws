package com.usermanagement.api.users;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.usermanagement.api.http.ApiException;
import com.usermanagement.api.http.RequestIdentity;

/** The signed-in user of a request: identity from the authorizer + profile from DynamoDB. */
public final class CurrentUser {

    private CurrentUser() {}

    /** 401 without identity, 404 without profile. */
    public static User require(APIGatewayProxyRequestEvent event, UserRepository users) {
        String userId = RequestIdentity.requireUserId(event);
        return users.findById(userId).orElseThrow(() -> notFound(userId));
    }

    /** Same 404 for endpoints that don't load the user first (conditional updates). */
    public static ApiException notFound(String userId) {
                return ApiException.notFound("Users.NotFound", "User not found",
                "The user with the identifier " + userId + " not found");
    }
}
