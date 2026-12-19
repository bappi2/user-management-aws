package com.usermanagement.api.ai;

import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.usermanagement.api.Endpoint;
import com.usermanagement.api.http.HttpResponses;
import com.usermanagement.api.quotas.QuotaFeature;
import com.usermanagement.api.quotas.Quotas;
import com.usermanagement.api.quotas.UsageView;
import com.usermanagement.api.users.CurrentUser;
import com.usermanagement.api.users.User;
import com.usermanagement.api.users.UserRepository;
import java.util.List;

/**
 * GET /v1/ai/capabilities: the "What I can answer" panel. Built from the SAME ToolRegistry the model gets, so the
 * panel and the model's tool list can't drift apart. No model call: free.
 */
public final class GetAssistantCapabilities implements Endpoint {

    /** One tool as the UI sees it. {@code requires} only for tools with a requirement (e.g. "PRO"). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolView(String name, String label, boolean available, String requires) {}

    public record Response(List<ToolView> tools, UsageView quota) {
        public Response {
            tools = List.copyOf(tools);
        }
    }

    private final UserRepository users;
    private final ToolRegistry tools;
    private final Quotas quotas;

    public GetAssistantCapabilities(UserRepository users, ToolRegistry tools, Quotas quotas) {
        this.users = users;
        this.tools = tools;
        this.quotas = quotas;
    }

    @Override
    public String routeKey() {
        return "GET /v1/ai/capabilities";
    }

    @Override
    public APIGatewayProxyResponseEvent handle(APIGatewayProxyRequestEvent event) {
        User user = CurrentUser.require(event, users);
        List<ToolView> views = tools.tools().stream()
                .map(tool -> new ToolView(tool.name(), tool.label(), tool.requires().metBy(user),
                        tool.requires().describe()))
                .toList();
        return HttpResponses.ok(new Response(views, UsageView.of(quotas.find(user, QuotaFeature.AI_CHAT))));
    }
}