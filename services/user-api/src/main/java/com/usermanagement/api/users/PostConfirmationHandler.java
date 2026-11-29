package com.usermanagement.api.users;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.CognitoUserPoolPostConfirmationEvent;
import com.amazonaws.services.lambda.runtime.logging.LogLevel;
import com.usermanagement.api.AwsClients;
import java.util.Locale;
import java.util.Map;
import org.crac.Core;
import org.crac.Resource;

/**
 * Cognito PostConfirmation trigger: creates the DynamoDB profile once the user has confirmed sign-up.
 * Evently: RegisterUserCommandHandler (the part after the identity provider call).
 */
public class PostConfirmationHandler
        implements RequestHandler<CognitoUserPoolPostConfirmationEvent, CognitoUserPoolPostConfirmationEvent>, Resource {

    static final String CONFIRM_SIGN_UP = "PostConfirmation_ConfirmSignUp";

    private final UserRepository users;

    /** Called by the Lambda runtime once per cold start. */
    public PostConfirmationHandler() {
        this(new DynamoDbUserRepository(AwsClients.dynamoDb(), AwsClients.requireEnv("TABLE_NAME")));
        Core.getGlobalContext().register(this);
    }

    public PostConfirmationHandler(UserRepository users) {
        this.users = users;
    }

    @Override
    public CognitoUserPoolPostConfirmationEvent handleRequest(CognitoUserPoolPostConfirmationEvent event, Context context) {
        if (!CONFIRM_SIGN_UP.equals(event.getTriggerSource())) {
            return event; // e.g. PostConfirmation_ConfirmForgotPassword: not a new user
        }

        Map<String, String> attributes = event.getRequest() != null && event.getRequest().getUserAttributes() != null
                ? event.getRequest().getUserAttributes()
                : Map.of();

        String sub = required(attributes, "sub", event);
        String email = required(attributes, "email", event).toLowerCase(Locale.ROOT);
        String firstName = optional(attributes, "given_name", context, sub);
        String lastName = optional(attributes, "family_name", context, sub);

        User user = new User(sub, email, firstName, lastName,
                Tier.FREE,
                0); // tutorialVersion: 0 until the user finishes a tutorial


        boolean created = users.insert(user);
        log(context, LogLevel.INFO, "PostConfirmation sub=" + user.id() + (created ? " profile created" : " profile already existed"));


        return event; // Cognito requires the event to be returned
    }

    /** SnapStart: read-only priming (runs once per snapshot, possibly several times). */
    @Override
    public void beforeCheckpoint(org.crac.Context<? extends Resource> crac) {
        users.findById("snapstart-priming");
    }

    @Override
    public void afterRestore(org.crac.Context<? extends Resource> crac) {
    }

        /** Missing sub/email = the profile would be unusable: fail loudly (Cognito aborts the confirmation). */
    private static String required(Map<String, String> attributes, String name, CognitoUserPoolPostConfirmationEvent event) {
        String value = attributes.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("PostConfirmation: missing " + name + " for userName=" + event.getUserName());
        }
        return value;
    }

    /** Missing name = still create the profile (the user can fix it later), but leave a trace. */
    private static String optional(Map<String, String> attributes, String name, Context context, String sub) {
        String value = attributes.get(name);
        if (value == null) {
            log(context, LogLevel.WARN, "PostConfirmation sub=" + sub + " missing " + name + ", using \"\"");
            return "";
        }
        return value;
    }

    private static void log(Context context, LogLevel level, String message) {
        if (context != null) {
            context.getLogger().log(message, level);
        } else {
            System.out.println(level + " " + message);
        }
    }

}
