package com.usermanagement.api;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;

/** Evently: IEndpoint. One implementation per use case. */
public interface Endpoint {

    String routeKey();

    APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event);
}
