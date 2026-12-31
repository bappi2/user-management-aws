import { Stack, StackProps, RemovalPolicy, CfnOutput, SecretValue, CfnDynamicReference, CfnDynamicReferenceService } from 'aws-cdk-lib';
import * as dynamodb from 'aws-cdk-lib/aws-dynamodb';
import { Construct } from 'constructs';
import { StageConfig } from '../config/types';
import * as path from 'path';
import { Duration } from 'aws-cdk-lib';          // or add Duration to your existing aws-cdk-lib import
import * as lambda from 'aws-cdk-lib/aws-lambda';
import * as logs from 'aws-cdk-lib/aws-logs';
import * as apigw from 'aws-cdk-lib/aws-apigateway';
import * as cognito from 'aws-cdk-lib/aws-cognito';
import * as iam from 'aws-cdk-lib/aws-iam';
import * as bedrock from 'aws-cdk-lib/aws-bedrock';
import * as crypto from 'crypto';
import * as cloudwatch from 'aws-cdk-lib/aws-cloudwatch';
import * as cwActions from 'aws-cdk-lib/aws-cloudwatch-actions';
import * as sns from 'aws-cdk-lib/aws-sns';
import * as fs from 'fs';
import * as s3 from 'aws-cdk-lib/aws-s3';
import * as s3deploy from 'aws-cdk-lib/aws-s3-deployment';
import * as cloudfront from 'aws-cdk-lib/aws-cloudfront';
import * as origins from 'aws-cdk-lib/aws-cloudfront-origins';
import { APP } from '../config/app';



export interface UserManagementStackProps extends StackProps {
  readonly config: StageConfig;
}

export class UserManagementStack extends Stack {
  public readonly table: dynamodb.TableV2;
  public readonly webUrl: CfnOutput;
  public readonly apiUrl: CfnOutput;


  constructor(scope: Construct, id: string, props: UserManagementStackProps) {
    super(scope, id, props);
    const { config } = props;

    this.table = new dynamodb.TableV2(this, 'Table', {
      tableName: `${APP.name}-${config.stage}`,
      partitionKey: { name: 'pk', type: dynamodb.AttributeType.STRING },
      sortKey: { name: 'sk', type: dynamodb.AttributeType.STRING },
      billing: dynamodb.Billing.onDemand(),
      pointInTimeRecoverySpecification: {
        pointInTimeRecoveryEnabled: config.pointInTimeRecovery,
      },
      removalPolicy: config.retainData ? RemovalPolicy.RETAIN : RemovalPolicy.DESTROY,
      timeToLiveAttribute: 'expiresAt',   // 6.1: DynamoDB deletes expired USAGE# items by itself (free)
      globalSecondaryIndexes: [
        {
          indexName: 'GSI1',
          partitionKey: { name: 'gsi1pk', type: dynamodb.AttributeType.STRING },
          sortKey: { name: 'gsi1sk', type: dynamodb.AttributeType.STRING },
        },
      ],
    });

    new CfnOutput(this, 'TableName', { value: this.table.tableName });

        // Evently: Keycloak realm
    const userPool = new cognito.UserPool(this, 'UserPool', {
      userPoolName: `${APP.name}-${config.stage}`,
      signInAliases: { email: true },
      signInCaseSensitive: false,
      selfSignUpEnabled: true,
      userVerification: {
        emailSubject: 'Your verification code',
        emailBody: 'Your verification code is {####}',
        emailStyle: cognito.VerificationEmailStyle.CODE,
      },
      // decided in 1.5b
      autoVerify: { email: true },
      standardAttributes: {
        email: { required: true, mutable: true },
        givenName: { required: true, mutable: true },
        familyName: { required: true, mutable: true },
      },
      passwordPolicy: {
        minLength: 8,
        requireLowercase: true,
        requireUppercase: true,
        requireDigits: true,
        requireSymbols: false,
      },
      accountRecovery: cognito.AccountRecovery.EMAIL_ONLY,
      removalPolicy: config.retainData ? RemovalPolicy.RETAIN : RemovalPolicy.DESTROY,
    });


    // ---------- Cognito domain (4.2c): OAuth endpoints for social sign-in ----------
    // https://<prefix>.auth.<region>.amazoncognito.com
    //   /oauth2/authorize   app sends the browser here (with identity_provider=Google)
    //   /oauth2/idpresponse Google sends the browser back here (Google's "redirect URI")
    //   /oauth2/token       Amplify exchanges the code for tokens
    const authDomain = userPool.addDomain('AuthDomain', {
      cognitoDomain: { domainPrefix: config.auth.domainPrefix },
      managedLoginVersion: cognito.ManagedLoginVersion.CLASSIC_HOSTED_UI,
    });
    new CfnOutput(this, 'AuthDomainUrl', { value: authDomain.baseUrl() });

    // ---------- Google sign-in (4.2c): Cognito federates to Google ----------
    const googleProvider = new cognito.UserPoolIdentityProviderGoogle(this, 'GoogleProvider', {
      userPool,
      clientId: config.auth.googleClientId,
      // Template contains {{resolve:ssm:/usermanagement/google-client-secret}}; CloudFormation reads the
      // value at deploy time, so it's never in git or cdk.out. (ssm-secure isn't allowed for this property.)
      clientSecretValue: SecretValue.cfnDynamicReference(
        new CfnDynamicReference(CfnDynamicReferenceService.SSM, config.auth.googleClientSecretParameter),
      ),
      scopes: ['openid', 'email', 'profile'],       // CDK default is only 'profile' → no email!
      attributeMapping: {
        email: cognito.ProviderAttribute.GOOGLE_EMAIL,
        emailVerified: cognito.ProviderAttribute.GOOGLE_EMAIL_VERIFIED,
        givenName: cognito.ProviderAttribute.GOOGLE_GIVEN_NAME,     // pool requires given_name
        familyName: cognito.ProviderAttribute.GOOGLE_FAMILY_NAME,   // pool requires family_name
      },
    });

    
    // ---------- Web hosting: private S3 bucket + CloudFront (Origin Access Control) ----------
    const webBucket = new s3.Bucket(this, 'WebBucket', {
      blockPublicAccess: s3.BlockPublicAccess.BLOCK_ALL,
      encryption: s3.BucketEncryption.S3_MANAGED,
      enforceSSL: true,
      removalPolicy: RemovalPolicy.DESTROY,
      autoDeleteObjects: true,   // lets `cdk destroy` delete a non-empty bucket
    });

    const securityHeaders = new cloudfront.ResponseHeadersPolicy(this, 'WebSecurityHeaders', {
      securityHeadersBehavior: {
        strictTransportSecurity: { accessControlMaxAge: Duration.days(365), includeSubdomains: true, override: true },
        contentTypeOptions: { override: true },
        frameOptions: { frameOption: cloudfront.HeadersFrameOption.DENY, override: true },
        referrerPolicy: { referrerPolicy: cloudfront.HeadersReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN, override: true },
        contentSecurityPolicy: {
          contentSecurityPolicy:
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
            "connect-src 'self' https://*.amazonaws.com https://*.amazoncognito.com; frame-ancestors 'none'; base-uri 'self'; form-action 'self'",
          override: true,
            

        },
      },
    });

    const distribution = new cloudfront.Distribution(this, 'WebDistribution', {
      defaultRootObject: 'index.html',
      defaultBehavior: {
        origin: origins.S3BucketOrigin.withOriginAccessControl(webBucket),
        viewerProtocolPolicy: cloudfront.ViewerProtocolPolicy.REDIRECT_TO_HTTPS,
        cachePolicy: cloudfront.CachePolicy.CACHING_OPTIMIZED,
        responseHeadersPolicy: securityHeaders,
        compress: true,
      },
      // SPA: unknown paths → index.html (S3 + OAC answers 403 for missing keys)
      errorResponses: [
        { httpStatus: 403, responseHttpStatus: 200, responsePagePath: '/index.html', ttl: Duration.seconds(0) },
        { httpStatus: 404, responseHttpStatus: 200, responsePagePath: '/index.html', ttl: Duration.seconds(0) },
      ],
      priceClass: cloudfront.PriceClass.PRICE_CLASS_100,   // US/Canada/Europe edges only (cheapest)
    });

    const webOrigin = `https://${distribution.distributionDomainName}`;
    const allowedOrigins = [...config.web.allowedOrigins, webOrigin];   // localhost (beta) + CloudFront

    // App client used by the React app (SRP + Google via OAuth) and the CLI (USER_PASSWORD)
    // Defined after the distribution: OAuth callback URLs need the CloudFront URL.
    const webClient = userPool.addClient('WebClient', {
      userPoolClientName: `${APP.name}-${config.stage}-web`,
      generateSecret: false,
      authFlows: { userSrp: true, userPassword: true },
      preventUserExistenceErrors: true,
      idTokenValidity: Duration.hours(1),
      accessTokenValidity: Duration.hours(1),
      refreshTokenValidity: Duration.days(30),
      supportedIdentityProviders: [
        cognito.UserPoolClientIdentityProvider.COGNITO,   // email + password (SRP)
        cognito.UserPoolClientIdentityProvider.GOOGLE,
      ],
      oAuth: {
        flows: { authorizationCodeGrant: true },          // code + PKCE (Amplify); no implicit flow
                scopes: [
          cognito.OAuthScope.OPENID,
          cognito.OAuthScope.EMAIL,
          cognito.OAuthScope.PROFILE,
          cognito.OAuthScope.COGNITO_ADMIN,   // aws.cognito.signin.user.admin: self-service APIs (deleteUser…) for Google users too
        ],
        // Allow-list: Cognito rejects any other redirect_uri. localhost only on beta (config.web.allowedOrigins)
        callbackUrls: allowedOrigins.map((origin) => `${origin}/auth/callback`),
        logoutUrls: allowedOrigins.map((origin) => `${origin}/login`),
      },
    });
    // The client references the provider by name ("Google"): create the provider first
    webClient.node.addDependency(googleProvider);

    new CfnOutput(this, 'UserPoolId', { value: userPool.userPoolId });
    new CfnOutput(this, 'UserPoolClientId', { value: webClient.userPoolClientId });

    const functionName = `${APP.name}-${config.stage}-api`;

    const logGroup = new logs.LogGroup(this, 'ApiFunctionLogs', {
      logGroupName: `/aws/lambda/${functionName}`,
      retention: logs.RetentionDays.ONE_WEEK,
      removalPolicy: RemovalPolicy.DESTROY,
    });

    // Shared by every Java function: same JAR, different handler class
    const javaFunctionProps = {
      runtime: lambda.Runtime.JAVA_21,
      architecture: lambda.Architecture.ARM_64,
      code: lambda.Code.fromAsset(path.join(__dirname, '../../services/user-api/target/user-api.jar')),
      memorySize: config.lambda.memorySize,
      environment: {
        TABLE_NAME: this.table.tableName,
        JAVA_TOOL_OPTIONS: '-XX:+TieredCompilation -XX:TieredStopAtLevel=1',
      },
      loggingFormat: lambda.LoggingFormat.JSON,
      snapStart: lambda.SnapStartConf.ON_PUBLISHED_VERSIONS,
      tracing: lambda.Tracing.ACTIVE,   // 6.4: X-Ray (free tier 100k traces/month); CDK adds the xray:Put* permissions
    };

    const apiFunction = new lambda.Function(this, 'ApiFunction', {
      ...javaFunctionProps,
      functionName,
      handler: 'com.usermanagement.api.ApiHandler::handleRequest',
      timeout: Duration.seconds(config.lambda.timeoutSeconds),
      logGroup,
      environment: {
        ...javaFunctionProps.environment,
        ALLOWED_ORIGINS: allowedOrigins.join(','),
      },
    });



    // Least privilege: exactly what GetUserProfile / UpdateUserProfile (and priming) use
    this.table.grant(apiFunction, 'dynamodb:GetItem', 'dynamodb:UpdateItem');

    // SnapStart only applies to published versions → API Gateway must call an alias, not $LATEST
    const liveAlias = new lambda.Alias(this, 'ApiFunctionLive', {
      aliasName: 'live',
      version: apiFunction.currentVersion,
    });

        // Cognito PostConfirmation trigger (Evently: RegisterUserCommandHandler)
    const postConfirmationName = `${APP.name}-${config.stage}-post-confirmation`;

    const postConfirmationLogs = new logs.LogGroup(this, 'PostConfirmationLogs', {
      logGroupName: `/aws/lambda/${postConfirmationName}`,
      retention: logs.RetentionDays.ONE_WEEK,
      removalPolicy: RemovalPolicy.DESTROY,
    });

    const postConfirmationFunction = new lambda.Function(this, 'PostConfirmationFunction', {
      ...javaFunctionProps,
      functionName: postConfirmationName,
      handler: 'com.usermanagement.api.users.PostConfirmationHandler::handleRequest',
      timeout: Duration.seconds(5),   // Cognito waits at most 5 s for a trigger
      logGroup: postConfirmationLogs,
    });

    this.table.grant(postConfirmationFunction, 'dynamodb:PutItem', 'dynamodb:GetItem');

    const postConfirmationAlias = new lambda.Alias(this, 'PostConfirmationLive', {
      aliasName: 'live',
      version: postConfirmationFunction.currentVersion,
    });

    userPool.addTrigger(cognito.UserPoolOperation.POST_CONFIRMATION, postConfirmationAlias);

    // ---------- 6.2: AI assistant (own function: long timeout, the ONLY one allowed to call Bedrock) ----------
    if (!config.ai.model.startsWith('us.')) {
      throw new Error(`ai.model must be a 'us.' inference profile (requests stay in US regions), got: ${config.ai.model}`);
    }
    const chatFunctionName = `${APP.name}-${config.stage}-chat`;

    // 6.2f: Bedrock guardrail, only where config.ai.guardrail. Java calls ApplyGuardrail TWICE per question
    // (newest user message + final reply), never on every model call. Two-way door: strengths tuned on beta.
    const guardrailEnv: Record<string, string> = {};
    let guardrail: bedrock.CfnGuardrail | undefined;
    if (config.ai.guardrail) {
      const guardrailProps: bedrock.CfnGuardrailProps = {
        name: chatFunctionName,
        description: 'Assistant (6.2f): prompt attacks on the question, harmful content on question and answer',
        // Required by AWS but unused: ApplyGuardrail only reports, Java answers with its own fixed text.
        blockedInputMessaging: "Sorry, I can't help with that.",
        blockedOutputsMessaging: "Sorry, I can't help with that.",
        contentPolicyConfig: {
          filtersConfig: [
            // Jailbreak / injection: only checked on input (AWS requires outputStrength NONE for it).
            { type: 'PROMPT_ATTACK', inputStrength: 'HIGH', outputStrength: 'NONE' },
            ...['HATE', 'INSULTS', 'SEXUAL', 'VIOLENCE', 'MISCONDUCT'].map((type) => ({
              type, inputStrength: 'MEDIUM', outputStrength: 'MEDIUM',
            })),
          ],
        },
      };
      guardrail = new bedrock.CfnGuardrail(this, 'ChatGuardrail', guardrailProps);

      // A version is a frozen snapshot of the settings. Its description carries a hash of them, so changing
      // a setting creates a NEW version (CloudFormation replaces the resource) and the Lambda gets the new
      // number in the same deploy. Without this the version would silently keep the old settings.
      const settingsHash = crypto.createHash('sha256').update(JSON.stringify(guardrailProps)).digest('hex').slice(0, 12);
      const guardrailVersion = new bedrock.CfnGuardrailVersion(this, 'ChatGuardrailVersion', {
        guardrailIdentifier: guardrail.attrGuardrailId,
        description: `settings ${settingsHash}`,
      });

      guardrailEnv.AI_GUARDRAIL_ID = guardrail.attrGuardrailId;
      guardrailEnv.AI_GUARDRAIL_VERSION = guardrailVersion.attrVersion;
      // For the comparison harness: GUARDRAIL_ID=… GUARDRAIL_VERSION=… (false-positive check on real questions)
      new CfnOutput(this, 'GuardrailId', { value: guardrail.attrGuardrailId });
      new CfnOutput(this, 'GuardrailVersion', { value: guardrailVersion.attrVersion });
    }

    const chatLogs = new logs.LogGroup(this, 'ChatFunctionLogs', {
      logGroupName: `/aws/lambda/${chatFunctionName}`,
      retention: logs.RetentionDays.ONE_WEEK,
      removalPolicy: RemovalPolicy.DESTROY,
    });

    const chatFunction = new lambda.Function(this, 'ChatFunction', {
      ...javaFunctionProps,
      functionName: chatFunctionName,
      handler: 'com.usermanagement.api.ai.ChatHandler::handleRequest',
      timeout: Duration.seconds(config.ai.timeoutSeconds),
      logGroup: chatLogs,
      environment: {
        ...javaFunctionProps.environment,
        ALLOWED_ORIGINS: allowedOrigins.join(','),
        AI_MODEL: config.ai.model,
        AI_MAX_TOOL_ROUNDS: String(config.ai.maxToolRounds),
        AI_TIME_BUDGET_SECONDS: String(config.ai.timeBudgetSeconds),
        AI_MAX_TOKENS: String(config.ai.maxTokens),
        AI_MAX_TOOL_OUTPUT_BYTES: String(config.ai.maxToolOutputBytes),
        ...guardrailEnv,   // empty when ai.guardrail is false → Java uses ContentGuard.OFF
      },
    });

    // Same table actions as the API function: user GetItem, quota UpdateItem (consume/refund) + GetItem (usage tool)
    this.table.grant(chatFunction, 'dynamodb:GetItem', 'dynamodb:UpdateItem');

    // Bedrock: the us. inference profile + the foundation model in the US regions it routes to. Nothing else.
    chatFunction.addToRolePolicy(new iam.PolicyStatement({
      actions: ['bedrock:InvokeModel'],   // Converse is authorized as InvokeModel
      resources: [
        `arn:aws:bedrock:${this.region}:${this.account}:inference-profile/${config.ai.model}`,
        `arn:aws:bedrock:us-*::foundation-model/${config.ai.model.slice('us.'.length)}`,
      ],
    }));

    // 6.2f: ApplyGuardrail on THIS guardrail only (no statement at all where the guardrail is off).
    if (guardrail) {
      chatFunction.addToRolePolicy(new iam.PolicyStatement({
        actions: ['bedrock:ApplyGuardrail'],
        resources: [guardrail.attrGuardrailArn],
      }));
    }

    const chatAlias = new lambda.Alias(this, 'ChatFunctionLive', {
      aliasName: 'live',
      version: chatFunction.currentVersion,
    });


    // 6.4: one JSON line per API request, incl. the ones API Gateway answers itself (401/403/404/429): their
    // requestId (in our Problem Details) becomes searchable. Needs the account's API Gateway logging role
    // (PipelineStack). No IP address and no body (privacy); the user's sub only when signed in.
    const accessLogs = new logs.LogGroup(this, 'ApiAccessLogs', {
      logGroupName: `/aws/apigateway/${APP.name}-${config.stage}-access`,
      retention: logs.RetentionDays.ONE_WEEK,
      removalPolicy: RemovalPolicy.DESTROY,
    });

    const api = new apigw.RestApi(this, 'Api', {
      restApiName: `${APP.name}-${config.stage}`,
      deployOptions: {
        stageName: config.stage,
        throttlingRateLimit: config.api.throttleRateLimit,
        throttlingBurstLimit: config.api.throttleBurstLimit,
        tracingEnabled: true,   // 6.4: X-Ray from API Gateway into the Lambda (one trace per request)
        accessLogDestination: new apigw.LogGroupLogDestination(accessLogs),
        accessLogFormat: apigw.AccessLogFormat.custom(JSON.stringify({
          requestId: '$context.requestId',
          time: '$context.requestTime',
          method: '$context.httpMethod',
          resource: '$context.resourcePath',
          status: '$context.status',
          errorType: '$context.error.responseType',   // e.g. THROTTLED, UNAUTHORIZED (set when API Gateway answered)
          latencyMs: '$context.responseLatency',
          integrationMs: '$context.integration.latency',
          userId: '$context.authorizer.claims.sub',
          xrayTraceId: '$context.xrayTraceId',
        })),
      },
      defaultCorsPreflightOptions: {
        allowOrigins: allowedOrigins,
        allowMethods: ['GET', 'PUT', 'POST', 'OPTIONS'],
        allowHeaders: ['Content-Type', 'Authorization'],
        maxAge: Duration.hours(1),
      },


    });
        
    // Evently: .RequireAuthorization()
    const authorizer = new apigw.CognitoUserPoolsAuthorizer(this, 'UserPoolAuthorizer', {
      cognitoUserPools: [userPool],
      authorizerName: `${APP.name}-${config.stage}-cognito`,
    });

    
    // Validate request bodies (FluentValidation-equivalent at the edge)
    const bodyValidator = api.addRequestValidator('BodyValidator', {
      requestValidatorName: 'body-validator',
      validateRequestBody: true,
      validateRequestParameters: false,
    });

    // Evently: UpdateUserProfile.Request
    const updateUserProfileModel = api.addModel('UpdateUserProfileModel', {
      modelName: 'UpdateUserProfileRequest',
      contentType: 'application/json',
      schema: {
        schema: apigw.JsonSchemaVersion.DRAFT4,
        type: apigw.JsonSchemaType.OBJECT,
        required: ['firstName', 'lastName'],
        additionalProperties: false,
        properties: {
          firstName: { type: apigw.JsonSchemaType.STRING, minLength: 1, maxLength: 100 },
          lastName: { type: apigw.JsonSchemaType.STRING, minLength: 1, maxLength: 100 },
        },
      },
    });
    // 4.3d: UpdateTutorialProgress.Request
    const updateTutorialModel = api.addModel('UpdateTutorialModel', {
      modelName: 'UpdateTutorialRequest',
      contentType: 'application/json',
      schema: {
        schema: apigw.JsonSchemaVersion.DRAFT4,
        type: apigw.JsonSchemaType.OBJECT,
        required: ['version'],
        additionalProperties: false,
        properties: {
          version: { type: apigw.JsonSchemaType.INTEGER, minimum: 1 },
        },
      },
    });


    // Errors API Gateway answers itself (before/without Java): same Problem Details shape as Java.
    // $context.requestId = the Lambda's getRequestContext().getRequestId() → one ID to search in CloudWatch.
    // CORS: '*' so the browser can read the error (no credentials are sent with these responses).
    const problem = (code: string, title: string, status?: number) =>
      `{"type":"about:blank","title":"${title}",${status ? `"status":${status},` : ''}"code":"${code}",` +
      `"detail":$context.error.messageString,"requestId":"$context.requestId"}`;

    const gatewayProblem = (id: string, type: apigw.ResponseType, code: string, title: string, status?: number) =>
      api.addGatewayResponse(id, {
        type,
        statusCode: status ? String(status) : undefined,   // undefined = keep API Gateway's status (DEFAULT_4XX/5XX)
        responseHeaders: {
          'Content-Type': "'application/problem+json'",
          'Access-Control-Allow-Origin': "'*'",
          'Cache-Control': "'no-store'",   // 6.4: same as every Java response
        },
        templates: { 'application/json': problem(code, title, status) },
      });

    // Same construct IDs as before → updated in place
    gatewayProblem('BadRequestBody', apigw.ResponseType.BAD_REQUEST_BODY, 'Request.ValidationFailed', 'Invalid request body', 400);
    gatewayProblem('Unauthorized', apigw.ResponseType.UNAUTHORIZED, 'Auth.Unauthorized', 'Not signed in', 401);
    gatewayProblem('AccessDenied', apigw.ResponseType.ACCESS_DENIED, 'Auth.Forbidden', 'Access denied', 403);
    gatewayProblem('Default4xx', apigw.ResponseType.DEFAULT_4XX, 'Request.Failed', 'Request failed');
    gatewayProblem('Default5xx', apigw.ResponseType.DEFAULT_5XX, 'Server.Error', 'Something went wrong');

    // New: specific cases with their own code (otherwise they'd only get the generic default)
    gatewayProblem('MissingAuthToken', apigw.ResponseType.MISSING_AUTHENTICATION_TOKEN, 'Route.NotFound', 'Route not found', 404);
    gatewayProblem('Throttled', apigw.ResponseType.THROTTLED, 'Request.Throttled', 'Too many requests', 429);
    gatewayProblem('RequestTooLarge', apigw.ResponseType.REQUEST_TOO_LARGE, 'Request.TooLarge', 'Request too large', 413);
    gatewayProblem('IntegrationTimeout', apigw.ResponseType.INTEGRATION_TIMEOUT, 'Server.Timeout', 'Request timed out', 504);


    const integration = new apigw.LambdaIntegration(liveAlias);


    const v1 = api.root.addResource('v1');
    const users = v1.addResource('users');


   // Evently: GetUserProfile / UpdateUserProfile (.RequireAuthorization -> Cognito later)
    const profile = users.addResource('profile');
    profile.addMethod('GET', integration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
    });
    profile.addMethod('PUT', integration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
      requestValidator: bodyValidator,
      requestModels: { 'application/json': updateUserProfileModel },
    });
        // 4.3: who am I + tier + tutorialVersion
    const me = users.addResource('me');
    me.addMethod('GET', integration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
    });

    // 4.3d: tutorial progress (only upwards; conditional UpdateItem in Java)
    me.addResource('tutorial').addMethod('PUT', integration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
      requestValidator: bodyValidator,
      requestModels: { 'application/json': updateTutorialModel },
    });

    const demo = v1.addResource('demo');
    // 4.3: demo of a tier-gated endpoint (Java returns 403 Tier.Required below PRO)
    demo.addResource('pro').addMethod('GET', integration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
    });

    // 6.2: POST /v1/ai/chat → ChatFunction. Model = shape (contract limits); Java checks the rest (roles, 20,000 total)
    const chatModel = api.addModel('ChatModel', {
      modelName: 'ChatRequest',
      contentType: 'application/json',
      schema: {
        schema: apigw.JsonSchemaVersion.DRAFT4,
        type: apigw.JsonSchemaType.OBJECT,
        required: ['messages'],
        additionalProperties: false,
        properties: {
          messages: {
            type: apigw.JsonSchemaType.ARRAY,
            minItems: 1,
            maxItems: 20,
            items: {
              type: apigw.JsonSchemaType.OBJECT,
              required: ['role', 'content'],
              additionalProperties: false,
              properties: {
                role: { type: apigw.JsonSchemaType.STRING, enum: ['user', 'assistant'] },
                content: { type: apigw.JsonSchemaType.STRING, minLength: 1, maxLength: 2000 },
              },
            },
          },
        },
      },
    });

    const aiResource = v1.addResource('ai');   // same construct ID 'ai' as before → no resource replaced
    const chatIntegration = new apigw.LambdaIntegration(chatAlias);
    aiResource.addResource('chat').addMethod('POST', chatIntegration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
      requestValidator: bodyValidator,
      requestModels: { 'application/json': chatModel },
    });

    // 6.2e: GET /v1/ai/capabilities → same ChatFunction (it owns the tool registry); no Bedrock call
    aiResource.addResource('capabilities').addMethod('GET', chatIntegration, {
      authorizer,
      authorizationType: apigw.AuthorizationType.COGNITO,
    });
    // ---------- Upload the built React app ----------
    const webDist = path.join(__dirname, '../../apps/web/dist');

    // Hashed JS/CSS: cache for a year (a new build = new file names)
    new s3deploy.BucketDeployment(this, 'WebAssets', {
      sources: [s3deploy.Source.asset(webDist, { exclude: ['index.html'] })],
      destinationBucket: webBucket,
      cacheControl: [s3deploy.CacheControl.fromString('public, max-age=31536000, immutable')],
      prune: false,
    });

    // index.html + runtime config: never cached, so a new deploy is visible immediately
    new s3deploy.BucketDeployment(this, 'WebEntry', {
      sources: [
        s3deploy.Source.data('index.html', fs.readFileSync(path.join(webDist, 'index.html'), 'utf8')),
        s3deploy.Source.jsonData('config.json', {
          stage: config.stage,
          region: this.region,
          apiUrl: api.url,
          userPoolId: userPool.userPoolId,
          userPoolClientId: webClient.userPoolClientId,
          oauthDomain: `${config.auth.domainPrefix}.auth.${this.region}.amazoncognito.com`,

        }),
      ],
      destinationBucket: webBucket,
      cacheControl: [s3deploy.CacheControl.noCache()],
      prune: false,
      distribution,
      distributionPaths: ['/index.html', '/config.json'],
    });

        // ---------- 6.4b: alarms → SNS email, only where config.monitoring.alarms (off = nothing created, $0) ----------
    // 5 alarms + 2 custom metrics per stage: inside the CloudWatch free tier (10 + 10 per ACCOUNT).
    // Email: subscribe by CLI (never in this public repo), see the AlarmTopicArn output.
    if (config.monitoring.alarms) {
      const alarmTopic = new sns.Topic(this, 'AlarmTopic', { topicName: `${APP.name}-${config.stage}-alarms` });
      new CfnOutput(this, 'AlarmTopicArn', { value: alarmTopic.topicArn });
      const notify = new cwActions.SnsAction(alarmTopic);
      const namespace = `${APP.stackPrefix}/${config.stage}`;

      // Custom metrics from the ai.chat log line (raw JSON on stdout, see AskAssistant.log).
      // Input + output tokens go into ONE metric (two filters, same name = one billed metric).
      const tokens = { metricNamespace: namespace, metricName: 'AiTokens' };
      chatLogs.addMetricFilter('AiInputTokensFilter', {
        ...tokens,
        filterPattern: logs.FilterPattern.literal('{ $.event = "ai.chat" && $.outcome = "answered" }'),
        metricValue: '$.inputTokens',
      });
      chatLogs.addMetricFilter('AiOutputTokensFilter', {
        ...tokens,
        filterPattern: logs.FilterPattern.literal('{ $.event = "ai.chat" && $.outcome = "answered" }'),
        metricValue: '$.outputTokens',
      });
      chatLogs.addMetricFilter('AiUnavailableFilter', {
        metricNamespace: namespace,
        metricName: 'AiUnavailable',
        filterPattern: logs.FilterPattern.literal('{ $.event = "ai.chat" && $.status = 503 }'),
        metricValue: '1',
      });

      const alarm = (id: string, description: string, metric: cloudwatch.IMetric, threshold: number,
                     evaluationPeriods = 1) => {
        const a = new cloudwatch.Alarm(this, id, {
          alarmName: `${APP.name}-${config.stage}-${id}`,
          alarmDescription: description,
          metric,
          threshold,
          evaluationPeriods,
          comparisonOperator: cloudwatch.ComparisonOperator.GREATER_THAN_OR_EQUAL_TO_THRESHOLD,
          treatMissingData: cloudwatch.TreatMissingData.NOT_BREACHING,   // no traffic = fine, not "insufficient data"
        });
        a.addAlarmAction(notify);
        return a;
      };
      const fiveMinutes = Duration.minutes(5);

      alarm('Api5xx', 'API answered 5xx (our bug or AWS trouble)',
        api.metricServerError({ period: fiveMinutes, statistic: 'Sum' }), 1);
      alarm('ChatErrors', 'Chat Lambda crashed (unhandled error, timeout)',
        chatFunction.metricErrors({ period: fiveMinutes, statistic: 'Sum' }), 1);
      alarm('ChatSlow', 'Chat p90 duration over 20 s for 15 minutes (API Gateway gives up at 29 s)',
        chatFunction.metricDuration({ period: fiveMinutes, statistic: 'p90' }), 20_000, 3);
      alarm('AiUnavailable', 'Bedrock unavailable 3+ times in 15 minutes (503 Ai.Unavailable)',
        new cloudwatch.Metric({ namespace, metricName: 'AiUnavailable', period: Duration.minutes(15), statistic: 'Sum' }), 3);
      alarm('AiTokensDaily', `Assistant used ${config.monitoring.dailyTokenAlarm} tokens or more in one day (cost)`,
        new cloudwatch.Metric({ namespace, metricName: 'AiTokens', period: Duration.days(1), statistic: 'Sum' }),
        config.monitoring.dailyTokenAlarm);
    }
    this.webUrl = new CfnOutput(this, 'WebUrl', { value: webOrigin });


    this.apiUrl = new CfnOutput(this, 'ApiUrl', { value: api.url });


  }
}
