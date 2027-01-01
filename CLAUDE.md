# user-management-aws

I'm learning React, AWS CDK, Java Lambda and DynamoDB. Explain what you do, go step by step.
Claude does not modify code: Claude explains, I make the changes myself.

## Stack
- infra/: AWS CDK (TypeScript). One app: stack UserManagement-Pipeline, which deploys stages beta and prod
  (stacks UserManagement-beta, UserManagement-prod)
- services/user-api/: Java Lambda (Maven, compile with release 21; local JDK is 27)
- apps/web/: React 19 + Vite + TypeScript SPA, Amplify auth library (hosted on S3 + CloudFront)
- docs/: architecture diagram + work log (no platform/ folder: the pipeline must be in the same CDK app as its stages)

## Architecture
![Architecture](docs/architecture.svg)

Source: [docs/architecture.svg](docs/architecture.svg). Everything shown is deployed (Phases 1–3).
History of what was built: [docs/WORKLOG.md](docs/WORKLOG.md).

Pipeline in the console (reference, Nov 2026): Source → Build (Synth) → UpdatePipeline (SelfMutate) → Assets (7 actions)
→ beta (Prepare, Deploy, SmokeTest) → prod (PromoteToProd approval, Prepare, Deploy, SmokeTest).
![CodePipeline console](docs/pipeline-console.png)

The app on prod (reference, Nov 28 2026, end of Phase 5): auth card (Sign in / Create account tabs, Google button,
forgot password) and the signed-in area (sidebar with locked PRO item, tier badge, Replay tutorial, sign out).

<img src="docs/screenshot-sign-in.png" alt="Sign-in page on prod" width="380"> <img src="docs/screenshot-app.png" alt="Signed-in app with sidebar on prod" width="380">

## Decisions
- Build order: infra → backend → frontend
- One AWS account for now (456423665721, us-west-2): pipeline, beta and prod all live there (decided in 3.0:
  multi-account is overkill while learning). Later path: AWS Organizations + prod account, `cdk bootstrap --trust`,
  `crossAccountKeys: true`, per-stage accounts in environments.ts
- AWS account comes from env var USER_MGMT_ACCOUNT (set in ~/.zshrc; validated as 12 digits in environments.ts).
  The pipeline passes it to CodeBuild (`env: { USER_MGMT_ACCOUNT: this.account }`)
- Config pattern: infra/config/types.ts + environments.ts (stage, env, retainData, pointInTimeRecovery, lambda, api, web.allowedOrigins)
- Project names (5.7): ONLY in `infra/config/app.ts` (`APP.name` = resource names `${APP.name}-${stage}`,
  `APP.stackPrefix` = stack/pipeline names, `APP.tag` = Project tag). Construct IDs stay literal (they drive logical
  IDs). New project: README "New project from this template" checklist. Use backticks for `${…}`, never `'…'`
- DynamoDB single-table design: table `usermanagement-${stage}`, keys pk/sk, GSI1 (gsi1pk/gsi1sk), PAY_PER_REQUEST.
  Access patterns + the 10 rules for adding one: [docs/dynamodb.md](docs/dynamodb.md) (add the row BEFORE coding)
- Names: max 100 chars (5.3): gateway model `maxLength: 100` + Java `Validation.maxLength` (`Validation.TooLong`)
- No VPC (DynamoDB is reached over IAM + HTTPS)
- Everything destroyable while learning (RemovalPolicy.DESTROY, retainData false)
- Tags: Project, Developer, ManagedBy, Stage
- API design follows my Evently project (bappi2/evently7, Users module), adapted for Cognito:
  - Registration = Cognito SignUp + ConfirmSignUp (email code); NO /v1/users/register (removed in 1.5b)
  - GET/PUT /v1/users/profile behind Cognito authorizer (ID token in `Authorization`); userId = claims.sub
  - One Lambda, router → one handler per use case; errors as RFC 9457 Problem Details
- REST API (apigateway.RestApi), proxy integration, stage name = config.stage, throttling from config
- Request validation: API Gateway models for shape (rejects at the edge, no Lambda cost) + Java validation
  for rules (authoritative, per-field errors). Gateway 400s use Problem Details (BAD_REQUEST_BODY gateway response)
- Java Lambda: plain Java (no framework), mirrors Evently file names (GetUserProfile, UpdateUserProfile,
  Endpoint ≈ IEndpoint, UserRepository ≈ IUserRepository); errors via ApiException → Problem Details
- `CurrentUser` (users package) = the one place for "signed-in user or 401/404": readers call
  `CurrentUser.require(event, users)`, conditional writers `throw CurrentUser.notFound(userId)`. Not on
  UserRepository (data layer, also used by the trigger, where HTTP 404 means nothing)
- PostConfirmation: missing sub/email → IllegalStateException naming the attribute + userName (Cognito aborts the
  confirmation); missing given/family name → "" + WARN log (profile still created)
- Static analysis (5.1): maven-pmd-plugin 3.28.0 with PMD engine 7.30.0 (`pmd.version`; the plugin's default PMD
  can't read JDK 27 class files: "Unsupported class file major version 71"), small ruleset
  `services/user-api/pmd-ruleset.xml` (unused private fields/methods/locals/params/assignments, unused imports,
  empty catch), `check` in `process-test-classes` → fails `mvn package` (and the pipeline) before the tests.
  Only provably unused PRIVATE code is flagged; package-private dead code needs a human/SonarQube.
  The `jrt-fs.jar` auxClasspath warning is generic (also in CodeBuild on corretto21) and harmless
- SpotBugs + FindSecBugs (5.6b): spotbugs-maven-plugin 4.10.5.0 + findsecbugs-plugin 1.14.0, effort Max, threshold
  Medium, `check` in `process-test-classes` (gates `mvn package` like PMD). Accepted findings ONLY in
  `services/user-api/spotbugs-exclude.xml`, each with a comment (today: EI_EXPOSE_REP2 on injected `users`/`dynamo`).
  Lists kept in objects are immutable copies (`List.copyOf`, null-safe)
- SonarQube Cloud (5.6b): free because the repo is public; Automatic Analysis (SonarQube's servers, no pipeline
  change, no token). Dashboard, not a gate. Making the repo private would need a paid plan or CI-based analysis
  Dependency risks: fix what SHIPS (Lambda JAR, browser bundle) first; build-only npm tools (CDK synth, jest,
  eslint, vite) are low priority. Jackson bumped 2.18.2 → 2.23.0 (5.6b)
- Same JAR, two handlers: ApiHandler (API Gateway) and users.PostConfirmationHandler (Cognito trigger,
  ≈ Evently RegisterUserCommandHandler); shared CDK `javaFunctionProps`
- DynamoDB items: `USER#<sub>/PROFILE` only. Written by PostConfirmation via PutItem + attribute_not_exists
  (idempotent on Cognito retries); only for triggerSource PostConfirmation_ConfirmSignUp (not ConfirmForgotPassword).
  Email uniqueness owned by Cognito (EMAIL# reservation item removed). Update via conditional UpdateItem; consistent reads
- Cognito: email sign-in, case-insensitive, required given_name/family_name (immutable after pool creation!),
  password policy 8+ upper/lower/digit, EMAIL_ONLY recovery, self sign-up with email code (default sender ~50/day).
  App client: no secret, SRP + USER_PASSWORD (password flow only for CLI testing), preventUserExistenceErrors, 1h tokens
- Google sign-in (4.2c): Cognito domain `https://<config.auth.domainPrefix>.auth.us-west-2.amazoncognito.com`
  (classic hosted UI, never shown: `identity_provider=Google` goes straight to Google). One Google Cloud project
  `user-management` + one Web OAuth client for beta AND prod (redirect URIs = both Cognito domains + `/oauth2/idpresponse`;
  consent screen External, Testing mode, test users only). Client ID in environments.ts (public); client secret in
  SSM Parameter Store String `/usermanagement/google-client-secret` (free; created by hand; CDK uses
  `{{resolve:ssm:…}}` so it's never in git/cdk.out; ssm-secure isn't allowed for this property; Cognito returns it via
  DescribeIdentityProvider anyway, so Secrets Manager adds little here). IdP scopes openid/email/profile, mapping
  email, email_verified, given_name, family_name. App client: COGNITO + Google, code flow only (no implicit), scopes
  openid/email/profile/aws.cognito.signin.user.admin (self-service APIs like deleteUser for Google users),
  callback `<origin>/auth/callback`, logout `<origin>/login` for every allowedOrigin (localhost only on beta).
  Client defined after the distribution (needs the CloudFront URL) + `addDependency(googleProvider)`.
  config.json carries `oauthDomain` (no https://)
- Trigger: SnapStart + alias + read-only priming; timeout 5s (Cognito limit). Admin-created users don't fire it
- IAM narrowed: API fn GetItem+UpdateItem; trigger fn PutItem+GetItem
- Authorizer errors: missing OR malformed token → 401 (UNAUTHORIZED), parseable but invalid/expired token → 403
  (ACCESS_DENIED); both Problem Details (sent as application/json: API Gateway ignores a Content-Type header on
  gateway responses). Gateway-error requestIds aren't in Lambda logs (needs access logs, 5.5).
  Frontend must treat 401 and 403 from /profile as "sign in again". Exception (4.3): 403 with code `Tier.Required`
  comes from Java (valid user, tier too low) → show upgrade prompt, not sign-in
- Error shape (5.2, full list in [docs/errors.md](docs/errors.md)): Problem Details + `code` (stable contract,
  `Area.Reason`, compare THIS in code/tests) + readable `title` (rewordable) + `requestId` ($context.requestId) +
  `errors[]` of FieldError(field = JSON name, code, message). Java: `ApiException(status, code, title, detail, errors)`,
  `HttpResponses.problem(e, requestId)`, `Validation.notBlank(field, label, value)`. Gateway: one CDK helper
  `gatewayProblem(id, type, code, title, status?)` for 9 gateway responses (BAD_REQUEST_BODY, UNAUTHORIZED,
  ACCESS_DENIED, MISSING_AUTHENTICATION_TOKEN → 404 Route.NotFound, THROTTLED, REQUEST_TOO_LARGE,
  INTEGRATION_TIMEOUT, DEFAULT_4XX/5XX without `status`: no template variable for the actual status)
- Tiers (4.3): enum `Tier` FREE < PRO (declaration order = rank via `includes`; add BUSINESS etc. at the end when
  needed). Stored as the name on USER#<sub>/PROFILE `tier`; missing/unknown → FREE (fail closed, no migration).
  PostConfirmation writes FREE. Read from DynamoDB on every gated call (not from the token: upgrades apply on the next
  request). `TierCheck.require(user, Tier.PRO)` → 403 Problem Details `Tier.Required`. API Gateway only checks
  identity; Java checks the tier. Users can't change their tier (no API); today: `aws dynamodb update-item` by hand
- Role ≠ plan ≠ status (decided Dec 19, from an external review; one-way door): **plan** = `tier` (FREE/PRO, paid,
  DynamoDB, set by Stripe in Phase 7); **role** = what staff may do (USER/ADMIN/SUPPORT) = Cognito group in the token
  (`cognito:groups`), NEVER derived from a plan; **status** = ACTIVE/SUSPENDED/DELETING on PROFILE (missing =
  ACTIVE; added with 6.8). Admin endpoints check the role server-side + audit log, when they exist
- B2C today (decided Dec 19): everything is owned by `USER#<sub>`. If an idea turns out B2B (companies pay for
  members), the owner becomes `WORKSPACE#<id>` (members, invitations, shared billing + quotas, tenant isolation):
  documented in docs/dynamodb.md "B2B option", NOT built; decide per project before its first data model
- Chat endpoint (6.2d-2): `ai.ChatHandler` (extends ApiHandler, own Lambda `<name>-<stage>-chat`) → `AskAssistant`
  validates (Java authoritative; gateway model `ChatRequest` = shape) → ChatService. Settings via AI_* env vars from
  `config.ai`. Tools are registered in `ChatHandler.endpoints` (a new project adds its tools there).
  `GET /v1/ai/capabilities` (6.2e, `GetAssistantCapabilities`) uses the SAME registry instance: `{tools: [{name, label,
  available, requires?}], quota}`; `requires` shown whenever a tool has a requirement, locked tools listed
- Quotas (6.1): package `quotas`. `QuotaFeature` enum = window + limit per tier (AI_CHAT: 7 days, FREE 3, PRO 100;
  a tier without an entry gets 0; tests fail if a feature/tier lacks a limit or a higher tier gets less). Item
  `USER#<sub>/USAGE#<feature>` (`used`, `windowStart`/`expiresAt` epoch seconds, table TTL on `expiresAt`); window
  starts at the first use, fixed. `DynamoDbUsageRepository` = AP7–AP9 in docs/dynamodb.md (conditional UpdateItems +
  `ALL_OLD` on failure, retry once if a window was started concurrently; 6.1c: operation id `lastConsumeId` /
  `lastRefundId` makes SDK retries after a lost response count once). `Quotas.consume(user, feature)` (count BEFORE
  the expensive work) → 429 `Quota.Exceeded` with Problem Details extension `resetAt`; `Quotas.refund(user, usage)`
  only when WE failed (same window only, never below 0); refusals/"no" answers still count. `Clock` injected
  (`Clock.fixed` in tests). GET /me returns `usage: {AI_CHAT: {used, limit, remaining, resetAt?}}` (loops over the
  enum). Demo `POST /v1/demo/quota` (`ConsumeQuotaDemo`) removed in 6.3b (the chat is the metered feature now). First POST route → CORS
  allowMethods includes POST. `ApiHandler` builds ONE DynamoDB client for both repositories
- Observability (6.4, decided Dec 25, budget: stay inside the CloudWatch free tier of 10 alarms + 10 custom metrics):
  API Gateway's account-wide CloudWatch logging role lives in the PIPELINE stack (`ApiGatewayAccount`, role RETAINed;
  one stack per account, deployed by UpdatePipeline before the stages). Access logs JSON per stage
  (`/aws/apigateway/<name>-<stage>-access`, 1 week, no IP/body), X-Ray on the stage + all Lambdas (no SDK instrumentation),
  `Cache-Control: no-store` on every Java response (`ApiHandler.noStore`) and gateway response. Alarms behind config
  `monitoring.alarms` per stage, **false on beta AND prod until paying users** (decided Dec 25; free tier is shared
  by every project in the account): false = no SNS topic, no metric filters, no alarms. Later prod only (5 alarms);
  SNS email subscribed BY CLI (email never in the public repo); test once by flipping beta on + `set-alarm-state`. Kill switch
  (6.4c): DynamoDB item `CONFIG#AI` / `SWITCH` (AP10; missing = ON, `enabled` BOOL false = OFF, not a BOOL = OFF,
  read error = last value) via `AiSwitch` / `DynamoDbAiSwitch`, 60 s cache, checked in `AskAssistant` before the quota
  → 503 `Ai.Disabled`. NOT SSM (decided Dec 30): the `ssm` SDK module grew the JAR 11.8 → 17.5 MB (+49%, every
  function); the table needs no new dependency/IAM. Commands in docs/dynamodb.md
- Tutorial (4.3d): `tutorialVersion` number on PROFILE (not written at insert: missing = 0; insert Map.of is at its
  10-pair max). GET /me returns it; PUT /v1/users/me/tutorial `{"version": n}` (model: integer ≥ 1; Java `atLeast`)
  → 204. One conditional UpdateItem `attribute_exists(pk) AND (attribute_not_exists(tutorialVersion) OR
  tutorialVersion < :v)` (atomic, no read-compare-write race) + `ReturnValuesOnConditionCheckFailure.ALL_OLD`:
  old item present → lower/equal = no-op 204; no item → 404
- GOTCHA: removing a REST API route via CDK can leave it live in the stage (Deployment snapshot is taken before
  CFN cleanup deletes the old Method). After removing routes, verify the stage with
  `aws apigateway get-export --stage-name <stage> --export-type oas30` and `create-deployment` if needed (hit twice:
  6.3b on Dec 24; after `create-deployment` the old route answers for ~30 s more, then 404). Run it AFTER the stage's
  pipeline deploy, per stage (beta and prod each)
- GOTCHA (6.4a, Dec 28): a NEW API deployment takes ~30 s to reach every API Gateway node, so a smoke test right
  after the deploy can still get the OLD answer (the no-store check failed once: stage switched 20:56:26, test a few
  seconds later; header there a minute later). Smoke checks on something a deploy CHANGES must retry (~6 × 10 s);
  recovery: "Retry failed actions" on the stage
- GOTCHA: API Gateway request models are per Content-Type; a non-JSON content type skips body validation.
  Java validation stays authoritative
- Lambda runtime: Java 21 on arm64, 1024 MB, low-level DynamoDB client + url-connection-client, SDK timeouts 3s/1s,
  JSON log format with levels, JAVA_TOOL_OPTIONS tiered compilation (level 1)
- SnapStart on published versions; API Gateway calls alias `live`; priming via CRaC beforeCheckpoint must be
  READ-ONLY (runs once per snapshot, possibly several times)
- Build before synth (order matters): `npm run build` in apps/web → `mvn package` in services/user-api →
  `cdk synth/diff` in infra. CDK synth fails if dist/index.html or the JAR is missing. Chain with `&&`.
  The pipeline's Synth step runs exactly this; locally it's only needed for `cdk diff`
- Pipeline (CDK Pipelines, infra/lib/pipeline-stack.ts, config in infra/config/pipeline.ts):
  - Source: GitHub bappi2/user-management-aws `main` via CodeConnections (GitHub App, no token in AWS)
  - Synth: CodeBuild STANDARD_7_0, runtime-versions nodejs 22 + corretto21; subshell commands
    `(cd apps/web && npm ci && npm run build)`, `(cd services/user-api && mvn -B package)` (JUnit tests + PMD gate the deploy),
    `(cd infra && npm ci && npx cdk synth)`; primaryOutputDirectory infra/cdk.out
  - Pipeline type V2, crossAccountKeys false (one account, no KMS key), self-mutating (UpdatePipeline stage)
  - Trigger (5.6b): push to `main` runs the pipeline UNLESS every changed file matches `PIPELINE.skipPaths`
    (`docs/**`, `*.md`, `**/*.md`; infra/config/pipeline.ts). `buildPipeline()` + `pipeline.pipeline.addTrigger` at the
    end of PipelineStack (after the last addStage). Exclude by folder, never by extension: doc images go in `docs/`
  - Stages: beta (post: SmokeTest) → prod (pre: ManualApprovalStep PromoteToProd, post: SmokeTest)
  - SmokeTest (shared `smokeTest(stage)` function): WebUrl 200, /config.json 200, profile without token 401,
    CORS preflight from WebUrl 204. URLs via `envFromCfnOutputs` (stack exposes `webUrl`/`apiUrl` CfnOutputs)
  - `UserManagementStage` (cdk.Stage) wraps the stack + tags; keeps `stackName: UserManagement-${stage}`
  - Deploy from the laptop ONLY for the pipeline stack itself (`npx cdk deploy UserManagement-Pipeline`), and only
    after pushing (first run pulls main). Everything else: `git push`. Approve prod in the console
- GOTCHA: changing the construct path (stack → Stage → pipeline) changes path-derived names: Lambda::Permission IDs,
  API Deployment hash, CloudFront origin Id, BucketDeployment `aws-cdk:cr-owned` tags. Harmless (no stateful
  resource replaced). Rule for `cdk diff`: red flag only if table / user pool / bucket / distribution is replaced
- GOTCHA: a push that changes the pipeline itself shows a "Cancelled" execution: SelfMutate updates the pipeline,
  cancels the old run and restarts on the same commit. App-only changes run straight through
- GOTCHA: `envFromCfnOutputs` needs the `CfnOutput` object, so the stack must keep it in a public field
  (`this.webUrl = new CfnOutput(...)`); same construct ID = no template change
- GOTCHA: CORS preflight returns 204 even for a disallowed origin; API Gateway answers with
  `Access-Control-Allow-Origin` set to an allowed origin and the BROWSER blocks the mismatch. Check the header, not the status
  (prod allows only its CloudFront URL, so localhost can't call the prod API)
- Frontend:
  - Amplify auth library only (no Amplify CLI/backend/hosting): signUp, confirmSignUp, signIn (SRP), signOut,
    resetPassword + confirmResetPassword (forgot password), signInWithRedirect({ provider: 'Google' }),
    fetchAuthSession (auto-refreshes tokens). Tokens stored in localStorage (Amplify default)
  - Google redirect sign-in (4.2c5): auth.ts adds `loginWith.oauth` (domain = config.oauthDomain, scopes = the client's,
    redirectSignIn `${window.location.origin}/auth/callback`, redirectSignOut `${origin}/login`, code) + imports
    `aws-amplify/auth/enable-oauth-listener`. On configure Amplify exchanges `?code=` itself (PKCE), strips it from the
    URL, fires Hub `signInWithRedirect` + `signedIn`; getCurrentUser() waits meanwhile (status stays `loading`).
    AuthCallbackPage (`/auth/callback`, in AuthLayout but outside GuestOnly): loading → "Signing you in…",
    signedIn → `/app`, `?error`/signedOut → "Sign-in failed". signOut for Google users redirects via Cognito
    `/logout` → `/login` (clears the Cognito session cookie; the in-memory signOutMessage is lost on that reload);
    password users: no redirect
  - Routing (4.1): React Router v8, declarative mode (`BrowserRouter` + `Routes`; v8 has no react-router-dom, import
    from `react-router`). App.tsx = route table only. Three layout routes: PublicLayout (`/`, `/privacy`, 404),
    AuthLayout (`/auth/callback`; `/login`, `/signup`, `/confirm?email=`, `/forgot-password`, `/reset-password?email=` inside GuestOnly),
    AppLayout sidebar (`/app`, `/app/profile` inside RequireAuth). Pages that need `?email=` redirect with
    `<Navigate replace>` when it's missing
  - Auth card (4.2b): AuthLayout = grey page + centred card. Login/signup pages show AuthTabs (NavLinks with `replace`,
    so the tab is the URL) + SocialButtons (Google button → signInWithRedirect) + "or" divider; confirm/forgot/reset
    pages show only their form. Forgot/reset UI says "If an account exists…" (preventUserExistenceErrors)
  - Auth state: AuthProvider (src/auth) sets `status` (loading | signedIn | signedOut) from Amplify Hub `signedIn` /
    `signedOut` events + one getCurrentUser() at startup; nobody sets it by hand. `useAuth()` exposes
    `{ status, signOutMessage, signOut(message?) }`; RequireAuth passes `from` (redirect-back) + the message to /login
  - Convention: `components/` = reusable forms reporting events via callback props (SignInForm, ProfileForm…);
    `pages/` = one file per URL wiring them to router/context. App name in `src/brand.ts` (APP_NAME) + index.html title
  - api.ts = single API client: ID token in `Authorization`, ApiError(status, problem), 401/403 → ProfilePage calls
    `signOut('Your session expired…')`. `isTierError` = 403 + code `Tier.Required` (upgrade prompt);
    `isAuthError` = 401/403 EXCEPT tier errors (otherwise a FREE user on a PRO page gets signed out); status-based
    on purpose (works without a body). ProfileForm shows `title` + `requestId` and field errors under the input
    whose name matches `field`
  - /me (4.4a): MeProvider (src/me) = layout route between RequireAuth and AppLayout; loads GET /me once per visit
    (setState only in promise callbacks + `active` guard: lint rule set-state-in-effect), exposes `{ me, error, reload }`
    via `useMe()`. Unmounts on sign-out → no stale tier from the previous user. `hasTier(me, tier)` mirrors Java
    `Tier.includes` (unknown tier → no access); UI hint only, the API enforces. Sidebar shows a tier badge
  - Gated pages (4.4b): route NOT tier-guarded (a locked page that explains itself sells the upgrade); page checks
    `hasTier` → `<UpgradePrompt required="PRO" />` without calling the API; server 403 `Tier.Required` (downgraded
    since /me loaded) → prompt + `reload()`. Sidebar item gets 🔒 + `.locked`. Template: ProPage (/app/pro)
  - Tutorial (4.4c): content + `CURRENT_TUTORIAL_VERSION` in src/tutorial/steps.ts (bump = everyone sees it once);
    `<Tutorial>` in AppLayout opens when `me.tutorialVersion < CURRENT` or on "Replay tutorial". Done/Skip both save
    (PUT version → reload); closes immediately, a failed save just shows it again next visit. Replay never saves
  - Assistant (6.3): `/app/assistant` (AssistantPage, lazy via `React.lazy`: react-markdown only in that chunk).
    Replies via `chat/MarkdownReply` (whitelist, no links/images/HTML: model output is untrusted). Conversation in
    component state only. `chat/history.ts` mirrors the server limits (20 / 2,000 / 20,000: keep in sync with
    AskAssistant + gateway model) and drops the oldest pairs. 429 `Quota.Exceeded` → disabled input + reset time;
    503 `Ai.Unavailable` → retry message (refunded)
  - GOTCHA: `npm run dev` does NOT type-check: a missing import is a blank page (ReferenceError in the Console).
    Run `npx tsc -b` when the page is blank. Router hooks throw outside `<BrowserRouter>`
  - Config: `config.ts` loadConfig() → dev uses .env.local (scripts/env-from-stack.sh, VITE_* vars incl.
    VITE_OAUTH_DOMAIN from output AuthDomainUrl without https://; rerun the script after adding a value);
    hosted build fetches /config.json written by CDK (s3deploy Source.jsonData, deploy-time tokens). Same dist/ for every stage
- CORS: allowed origins = config.web.allowedOrigins (beta: http://localhost:5173) + CloudFront URL (token).
  Three sources: RestApi defaultCorsPreflightOptions (OPTIONS), Java ApiHandler.withCors (echoes allowed Origin + Vary),
  gateway responses (all 9 via `gatewayProblem`) with `Access-Control-Allow-Origin: *`
- Hosting: private S3 bucket (BLOCK_ALL, enforceSSL, autoDeleteObjects) + CloudFront with Origin Access Control,
  HTTPS redirect, PRICE_CLASS_100, SPA fallback (403/404 → /index.html). Cache: hashed assets
  `public, max-age=31536000, immutable`; index.html + config.json `no-cache` + invalidated on deploy (two BucketDeployments, prune false)
- Security headers (ResponseHeadersPolicy): HSTS 1y, CSP `default-src 'self'; script-src 'self'; style-src 'self';
  connect-src 'self' https://*.amazonaws.com https://*.amazoncognito.com; frame-ancestors 'none'`, X-Frame-Options DENY,
  nosniff, referrer policy. amazoncognito.com is for Amplify's fetch to `/oauth2/token`; redirects to Cognito/Google
  are navigations, not covered by connect-src. CSP only exists on CloudFront (dev server has none)
- Hardening backlog: BEFORE REAL USERS: account linking (decided 4.2c6: deferred). Today the same email via password
  and via Google = two Cognito users, two subs, two profiles/tiers. Plan: PreSignUp trigger (Java); on
  PreSignUp_ExternalProvider, if a CONFIRMED native user has that email and Google says email_verified → 
  AdminLinkProviderForUser (Google becomes a second login for the same sub); on PreSignUp_SignUp, reject if a
  federated user owns the email. IAM via a hand-built pool ARN (grant on userPool.userPoolArn = circular dependency).
  Known quirk: the first linked sign-in fails once ("Already found an entry"), retry works.
  HIGH: stop using the root user (MFA on root, IAM Identity Center admin for console/CLI/approvals;
  prod was approved as root in 3.5); pipeline notifications (SNS/chatbot on approval waiting + failure);
  CodeBuild cache for npm/Maven; self-service account deletion (privacy page promises deletion on request); smoke test: route check via `get-export` + real sign-in (test user);
  Powertools (logging, metrics, tracing, idempotency); DynamoDB Local/Testcontainers tests;
  CodeDeploy canary on alias; disable USER_PASSWORD_AUTH in prod; SES for Cognito email; $default model or reject
  non-JSON content types; sync profile email when Cognito email changes;
  tokens in cookies (Amplify CookieStorage) instead of localStorage; update typescript-eslint when minimatch fix ships;
  custom domain + ACM (optional 2.6); multi-region DynamoDB later (TableV2 replicas; Lambda/API/Cognito are regional);
  Google client secret → Secrets Manager once there's a team / separate prod account; reproducible JAR
  (`project.build.outputTimestamp`: today every build changes the JAR hash → new Lambda versions on every deploy);
  publish Google consent screen (needs a verifiable domain for the privacy URL, i.e. custom domain)
- Prod readiness (before real users): retainData true, PITR on, table deletionProtection, separate account
  (deploy via pipeline: done in 3.5)

## Done
- 1.2: CDK app, stage config, DynamoDB table (deployed, tested, destroyed)
- 1.3: Placeholder Node Lambda (infra/lambda/placeholder) + REST API routes (deployed, tested, destroyed)
- 1.3b: Request validator + models for register / profile PUT, Problem Details gateway response (deployed, tested, destroyed)
- 1.4: Java Lambda in services/user-api (router, 3 endpoints, DynamoDbUserRepository, 8 JUnit tests); placeholder removed;
  arm64 + SnapStart + priming. Cold start: client 4.4s → 3.0s, billed 3.45s → 1.8s (deployed, tested, destroyed)

- 1.5a: Cognito User Pool + app client + Cognito authorizer on /profile; tested with real ID token (deployed, tested)
- 1.5b: Option B: Cognito SignUp + PostConfirmation trigger writes USER#<sub>; RegisterUser + /register removed;
  IAM narrowed; 11 JUnit tests; real end-to-end flow (sign-up → code → confirm → sign-in → GET/PUT profile) (deployed, tested, destroyed)

- 2.1: Vite + React + TypeScript app shell in apps/web (ESLint)
- 2.2: CORS (preflight, Lambda origin echo, gateway responses) + frontend config from stack outputs; 13 JUnit tests
- 2.3: Amplify auth: sign up, confirm code, sign in (SRP, password never sent), sign out, session survives reload
- 2.4: Profile page: GET/PUT /v1/users/profile with ID token, gateway vs Java validation errors, session-expired handling
- 2.5: S3 + CloudFront hosting (OAC, security headers, cache rules, SPA fallback) + runtime config.json.
  Live at the stack's WebUrl output

- 3.0: Decided: one account for now (two-account layout drafted, then dropped)
- 3.1: GitHub connection (CodeConnections, AVAILABLE)
- 3.2: UserManagementStage wraps the stack (stackName kept; path-churn diff reviewed, deployed, smoke-checked)
- 3.3: Pipeline stack (Source, Synth with React + Java + CDK, self-mutation, beta stage); deployed once from laptop
- 3.4: Beta SmokeTest via envFromCfnOutputs (added by git push → self-mutation)
- 3.5: Manual approval + prod stage + prod SmokeTest. Prod live (UserManagement-prod, its own pool/table/CloudFront URL)
- 3.7: Prod sign-up + profile save verified; failing JUnit test stopped the pipeline at Synth (beta/prod untouched,
  checked via LastUpdatedTime); `git revert` → green through beta and prod

- 4.1: React Router (a–d on `feature/4.1-router`): routes, AuthContext from Hub events + guards, sidebar app layout,
  public landing / privacy / 404 pages. Deployed beta + prod; deep links work via the CloudFront SPA fallback
- 4.2a: Forgot password (`/forgot-password` → email code → `/reset-password?email=`). Deployed beta + prod, tested on beta
- 4.2b: Auth card (Sign in / Create account tabs, Google button placeholder, "or" divider). Deployed beta + prod
- 4.2c1: Cognito domains usermanagement-beta / usermanagement-prod (ACTIVE, deployed)
- 4.2c2: Google Cloud project + OAuth client (both Cognito redirect URIs), consent screen in Testing
- 4.2c3: Client secret in SSM Parameter Store (free) instead of Secrets Manager
- 4.2c4: Google IdP + app client OAuth (code flow, callbacks, scopes) + CSP amazoncognito.com; diff reviewed
  (client updated in place, secret absent from cdk.out). Deployed beta + prod. Backend-only test via the raw
  `/oauth2/authorize` URL: user `google_<id>` (EXTERNAL_PROVIDER, email_verified true, names mapped) and
  PostConfirmation fired on first federated sign-in → `USER#<sub>/PROFILE` written, no Java change needed
- 4.2c5: React: Amplify oauth config, Google button (signInWithRedirect), `/auth/callback` page. Tested locally:
  Google → /app, claims, profile GET/PUT, sign out via Cognito /logout, same sub on re-sign-in, password users unchanged.
  Deployed beta (hosted Google sign-in incl. CSP token fetch) + prod
- 4.2c6: account linking deferred (backlog, before real users)
- 4.3a–c: Tier enum (FREE, PRO) + `tier` on PROFILE, GET /v1/users/me, TierCheck → 403 `Tier.Required`, demo
  GET /v1/demo/pro, CDK routes (Cognito authorizer, no model); 19 JUnit tests; diff reviewed (additions only).
  Deployed beta + prod. Beta test: old user /me → FREE (no tier attribute), /demo/pro 403 → update-item PRO →
  same token 200 (bappi2+umtest2 stays PRO for 4.4)
- 4.3d: tutorialVersion on User, GET /me field, PUT /v1/users/me/tutorial (upward-only conditional update, model);
  22 JUnit tests; diff reviewed (additions only). Deployed beta + prod; curl test on beta (0 → PUT 2 → PUT 1 no-op
  → 2; 0 / 2.5 / {} rejected by the gateway model)
- 4.4a–c: MeProvider + tier badge; ProPage + UpgradePrompt + locked sidebar item (downgrade while signed in →
  prompt, stays signed in); tutorial overlay + Replay. Quotas skipped (no real feature to meter yet). Deployed beta +
  prod (same asset hash); hosted beta test passed: umtest2 PRO, Google user FREE + upgrade prompt, fresh umtest3
  sees the tour once. **Phase 4 done**

- 5.1: Cleanup: PMD gate added (found 9 leftovers: unused imports, private `EMAIL`, 2-arg `log`), commented-out code
  and the old transactional insert removed, `emailPk` removed by hand, javadocs fixed, `CurrentUser` helper in all
  5 endpoints, PostConfirmation null checks (+2 tests written first, failed, then fixed); 24 JUnit tests.
  `cdk diff` reviewed: only JAR hash + Lambda Versions + `live` aliases. Deployed beta + prod (c592b25); PMD ran
  in CodeBuild (7.30.0, 0 violations, 24 tests)
- 5.2: Error shape: `code` + readable `title` + `requestId` + FieldError(field, code, message) in Java; 9 gateway
  responses with the same shape via `gatewayProblem` (unknown path 403 → 404 Route.NotFound; 429/413/504 + defaults
  now problem+json); frontend compares `code`, ProfileForm shows per-field errors + requestId; docs/errors.md.
  Removed unused `conflict()`, `email()`, `minLength()`. 25 JUnit tests. Diff reviewed: 5 gateway responses
  updated, 4 added, API Deployment, Lambda versions. Deployed beta + prod (da5d66b, asset index-C_b44jZF.js).
  Beta test: 401/404 shape via curl, "Invalid request body" + Request ID in the form, downgrade-while-signed-in →
  server 403 Tier.Required → upgrade prompt + badge FREE, still signed in (umtest2 restored to PRO)
- 5.3 slim: names max 100 chars (gateway model + Java `maxLength`, `Validation.TooLong`, boundary test 101);
  26 JUnit tests. 5.4: docs/dynamodb.md (items, AP1–AP6, planned P2–P6, 10 rules, cost). Deployed beta (881ec37)
- 5.7: `infra/config/app.ts` (APP.name / stackPrefix / tag) used for every name in the stack, stage, pipeline,
  bin/infra.ts, environments.ts; README.md with overview, build/deploy, OpenAPI export command, "New project from
  this template" checklist, before-real-users list. Proof: `cdk diff` of pipeline + beta + prod = no name/tag
  change (only JAR hash; prod also the pending 5.3 model). Deployed beta + prod (7585eda; prod model has maxLength,
  Project tag unchanged). **Phase 5 done (trimmed scope)**
- 5.6b + path filter (after Phase 5, Dec 1): SpotBugs + FindSecBugs gate (10 EI_EXPOSE findings: 2 fixed with
  `List.copyOf`, injected dependencies excluded), SonarQube Cloud Automatic Analysis (S6252 accepted), Jackson 2.23.0, pipeline trigger skips docs-only
  pushes. `cdk diff` pipeline: `[+] Triggers` + JAR hash only. Deployed beta + prod (8e7240d, run f62e4370;
  SpotBugs 0 in CodeBuild). Docs-only push afterwards: no pipeline execution (filter verified)

- 6.1 Quotas: `quotas` package (QuotaFeature limits per tier, USAGE# items with fixed window from first use, atomic
  conditional counting AP7–AP9, refund, 429 Quota.Exceeded + resetAt, /me usage, demo POST /v1/demo/quota, table TTL
  `expiresAt`); 41 JUnit tests. Beta test: 3 × 200 then 429, item used 3 / 7-day window. 6.1b polish (resetAt in
  whole seconds, demo message). Deployed beta + prod (56d58f1)

## Phase 4 plan (reusable starter for a future app)
Public landing page, social login, user tiers, sidebar for signed-in pages.
- 4.1: React Router; public `/`, `/login`, `/signup`, `/privacy`; protected `/app/*` layout with sidebar (frontend only)
- 4.2: a) forgot password, b) auth card, c) Google sign-in via Cognito federation: c1 Cognito domain (CDK) →
  c2 Google Cloud OAuth client + consent screen (redirect `https://<prefix>.auth.us-west-2.amazoncognito.com/oauth2/idpresponse`)
  → c3 client secret in SSM Parameter Store String (free) → c4 IdP + attribute mapping + app client OAuth callbacks
  (localhost, beta, prod) + CSP connect-src
  `https://*.amazoncognito.com` → c5 Amplify oauth config + signInWithRedirect → c6 account linking: deferred to
  the backlog (PostConfirmation for Google users verified in c4)
- 4.3: Tiers FREE < PRO for now (BUSINESS later = one enum line; enum order = rank; stored uppercase;
  missing/unknown → FREE = fail closed): `tier` on USER#<sub>/PROFILE (set by PostConfirmation), GET /v1/users/me,
  Java tier checks → 403 (DynamoDB, not Cognito groups: a payment webhook can change it instantly). Users can't
  change their tier. a) model b) /me + TierCheck + demo GET /v1/demo/pro c) CDK routes + deploy.
  d) Tutorial progress: `tutorialVersion` number on PROFILE (missing = 0), returned by /me, raised by the user via
  PUT /v1/users/me/tutorial `{"version": n}` (conditional: only upwards). Frontend shows the tutorial when
  stored < CURRENT_TUTORIAL_VERSION → a new tutorial version shows once to everyone, no migration
- 4.4: Tier-gated pages (locked sidebar items, upgrade prompt), tutorial overlay + "Replay tutorial", optional usage
  quotas per tier with rolling windows (used/limit/resetAt; conditional UpdateItem)
- Later (Stripe): billing state separate from tier (subscriptionStatus, stripeCustomerId, currentPeriodEnd,
  cancelAtPeriodEnd); tier changes only via webhook
- Later: custom domain, Stripe. Optional/paid: Apple sign-in (needs the $99/year Apple Developer Program; skipped
  for budget. Name only sent on first sign-in; pool requires given/family name)

## Phase 5 plan (hardening + template readiness; from the Nov 24 best-practices review)
One `feature/*` branch each, in this order. Item numbers refer to the review.
**Scope (decided Nov 28, trimmed same day):** user starts a NEW project right after Phase 5 → finish ASAP with only
what a new project needs: 5.1 ✅, 5.2 ✅, 5.3 SLIM (maxLength only), 5.4, 5.7 = end of Phase 5.
DEFERRED → moved into Phase 6 (Dec 1): 5.5 = 6.4, 5.6 = 6.5, rest of 5.3 = 6.6, 5.8 = 6.7 (5.6b done Dec 1).
- 5.1 Cleanup (17–19): dead/commented code, unused imports/emailPk, outdated javadocs; `requireUser` helper for
  find-or-404 (GetUserProfile, GetMe, GetProDemo); PostConfirmation null checks with a readable log line
- 5.2 Errors (1–5): docs/errors.md code list; Problem Details with readable `title` + `code` + `requestId`
  (API Gateway `getRequestContext().getRequestId()` = `$context.requestId`); FieldError(field, code, message) with
  JSON names; problem+json templates on DEFAULT_4XX/5XX (429/504/413). Java + gateway + api.ts in ONE branch
  (frontend switches from `title` to `code`, e.g. isTierError). Optional 405 (6)
- 5.3 SLIM Validation (7): maxLength 100 on names (gateway model + Java `maxLength`). DEFERRED rest (8–11, → 6.6): 415 for
  non-JSON bodies, pattern `\S`, control chars in Java (`\p{Cc}` in a gateway model: test on beta first),
  optional unknown-property field error
- 5.4 docs/dynamodb.md: access-pattern tables + the 10 rules, linked from CLAUDE.md (P1 tutorial already built).
  Claude writes it; rides on the 5.3 branch (one pipeline run)
- 5.5 (→ 6.4) Observability (13–14): API access logs (JSON), X-Ray, alarms → SNS; `Cache-Control: no-store` on API responses
- 5.6 (→ 6.5) Infra tests (15): Template.fromStack assertions (retention, IAM actions, authorizer on every method, CORS)
- 5.6b ✅ (Dec 1) Code quality (user's request): SpotBugs + FindSecBugs as a Maven plugin (free, gates `mvn package` like PMD);
  SonarQube (user has used it before): SonarQube Cloud is free for PUBLIC repos only, self-hosted needs a server
  (cost) → check repo visibility first. PMD (dead code, small ruleset) is added in 5.1
- 5.7 Template (12, 16): `appName` in config for every name, OpenAPI export, "New project" checklist in README.
  LAST step of Phase 5. Existing resource names must stay identical for this project (`cdk diff`: no replacement of
  table / user pool / bucket / distribution)
- 5.8 (→ 6.7, before real users) account linking, root user → Identity Center, USER_PASSWORD_AUTH only on beta (20),
  retainData/PITR/deletionProtection on prod (21), reproducible JAR (22)
Already done from the review: frontend 403 Tier.Required fix (4.4a), tutorialVersion P1 (4.3d)

## Phase 6 plan (AI assistant in the template + the deferred Phase 5 items; decided Dec 1)
**Goal:** every future project starts with auth, tiers, quotas and a working "ask the assistant" feature; a new project
only adds its own tools. One `feature/6.x-*` branch per slice, docs on the branch, merge = deploy (as before).
**Provider:** Amazon Bedrock (IAM role, no API key/secret, AWS bill + existing budget alert), behind one factory so it
can be switched to the Anthropic API directly (or Claude Platform on AWS) by config, without touching the chat logic.
**Pattern source:** a friend's site (Firebase auth, per-feature freemium quotas, chat with ~5 tools, "What it can answer"
panel, my-data tools gated on a linked account). Patterns only, no features copied.
**Scope (decided Dec 17): the FULL Phase 6 in the template before the new project** (not the short path 6.2e → 6.3).
Order: 6.2e → model comparison (~10 questions) → 6.3 chat page → 6.2f guardrails → 6.4 observability.
**Re-planned Dec 30** (after an external review, claims verified against the code): 6.4c kill switch → **6.4d review
fixes** → **6.5 tests (slim infra + Vitest for frontend logic)** → 6.8 account deletion (Step Functions) = **logical end
of Phase 6** (≈ 4 sessions from Dec 30). 6.6 moved into 6.7. 6.7 before real users stays parked (may wait for a real project; must be done before Stripe LIVE mode). Then **Phase 7 Stripe** (decided
Dec 17), then **Phase 8 feedback** (decided Dec 19), see below. **Template freeze after Phase 8** (decided Dec 19):
then the first real idea (customer conversations can start anytime, in parallel). Everything else from the Dec 19
review is "build per project when needed, backport if reusable" (see "Per project, backport if reusable"). Estimate ≈ 8–10 sessions. Haiku 5.5 quota (support case) switches `ai.model` whenever AWS approves.

### 6.1 Quotas (free; useful without AI)
- docs/dynamodb.md first: P2 → AP7. Item `USER#<sub>/USAGE#<feature>` (`used`, `windowStart`, type/createdAt/updatedAt);
  separate from PROFILE (hot counter vs. calm profile; independent window per feature)
- Window starts at the first use, fixed (not sliding); after `windowStart + window` everything resets at once
- Limits per tier in Java: `QuotaFeature` enum (e.g. `AI_CHAT`: window 7 days, FREE 3, PRO 100) next to `Tier`
- `Quotas.consume(user, feature)`: ONE conditional UpdateItem, atomic (two fast clicks can't both get the last slot):
  window expired → `used = 1`, new `windowStart`; `used < limit` → `used + 1`; else 429 `Quota.Exceeded` with `resetAt`
- `Quotas.refund(...)` (conditional `used - 1`) when the expensive call fails; refusals still count (they cost tokens)
- GET /me returns `usage: { aiChat: { used, limit, resetAt } }`; frontend shows "N left" / "unlocks <resetAt>"
- Tests first (JUnit with the fake repository): first use, under limit, at limit → 429, window expired → reset, refund
- IAM: API function also gets the UpdateItem it already has (same table); no new resource

### 6.2 Chat endpoint (Bedrock, pay per call)
- Prerequisites: enable Claude model access in the Bedrock console (us-west-2, one-time use-case form, free); check
  Bedrock pricing; pick the model (config, user decides after measuring a cheap vs. a stronger model on real questions)
- 6.2a Spike ✅ (Dec 14, no deploy): Anthropic Java SDK + Bedrock backend works (Haiku 4.5), but the SDK is 192 MB
  unzipped → NOT used in the Lambda (see Facts checked + "6.2 design" below)
- 6.2b **Changed Dec 15 (option B):** our own provider-neutral `AiClient` interface (see "6.2 design") +
  `BedrockConverseAiClient` (AWS SDK v2 `bedrockruntime`, Converse API; same SDK family as DynamoDB, a few MB) +
  `FakeAiClient` for tests. Config `ai: { model }` in environments.ts. SDK timeout ~25 s (< API Gateway 29 s),
  small retry count. Anthropic API later = one more `AiClient` implementation, only if ever needed
- 6.2c `AiTool` interface (≈ `Endpoint`): `name`, `description`, `inputSchema` (→ model), `label` (→ UI panel),
  `requires` (NONE | TIER(x) | later LINKED_ACCOUNT…), `run(user, input)`. Every tool gets the signed-in user (my data
  only, enforced in code). Requirement checked BEFORE `run`; unmet → short structured reason ("requires PRO") that the
  model explains (same idea as `TierCheck`). Demo tools: `get_my_profile` (NONE), `get_my_usage` (NONE), one PRO-only
  demo tool (tests the "not allowed" path from day one)
- 6.2d `ChatHandler` (own Lambda: same JAR, handler `ai.ChatHandler`, timeout ~60 s, own log group; IAM
  `bedrock:InvokeModel` on the inference profile + the foundation models it routes to, nothing else):
  `POST /v1/ai/chat` `{messages: [{role, content}]}` → `Quotas.consume` → agent loop (max 5 tool rounds + 20 s time
  budget, capped `max_tokens`) → `{reply, toolsUsed, quota}` (quota included: no extra /me call). System prompt: answer
  only from tool results, never invent numbers, say what you can't answer. Exact data (lists, numbers) formatted in
  code, not retyped by the model. Only the latest message may be `user`-written new input; history roles validated.
  Errors: 429 `Quota.Exceeded`, 503 `Ai.Unavailable` (+ refund). Details: "6.2 design" (approved)
- 6.2e `GET /v1/ai/capabilities`: labels + requirement status for this user, from the SAME tool registry (UI panel and
  model tool list can't drift apart)
- CDK: route + gateway model (messages array, max lengths), Cognito authorizer, `ai` config in environments.ts
- Tests: tool registry, requirement checks, loop with a fake AI client (no Bedrock in unit tests), quota/refund paths

### 6.2 design (APPROVED Dec 15: the one-way doors)
**Door map.** Two-way (decide fast, config): model, Converse vs. SDK (behind `AiClient`), Lambda settings, quota
numbers, loop limits, guardrails (adapter + CDK only). One-way (reviewed here before code): (1) `AiClient` + `AiTool`
interfaces, (2) the public `/v1/ai/*` contract, (3) what user data goes to the model and where, (4) storing
conversations (we don't).

**(1) Interfaces, package `com.usermanagement.api.ai`.** No AWS/Anthropic type outside the adapter class.
```java
public interface AiClient {                      // impl: BedrockConverseAiClient, FakeAiClient (tests)
    AiResponse complete(AiRequest request);      // timeout / throttle / 5xx → AiUnavailableException
}
record AiRequest(String system, List<AiMessage> messages, List<AiToolSpec> tools, int maxTokens) {}
record AiMessage(Role role, List<AiContent> content) {}           enum Role { USER, ASSISTANT }
sealed interface AiContent permits Text, ToolCall, ToolResult {}
record Text(String text) implements AiContent {}
record ToolCall(String id, String name, Map<String, Object> input) implements AiContent {}       // model → us
record ToolResult(String toolCallId, String json, boolean error) implements AiContent {}        // us → model
record AiToolSpec(String name, String description, Map<String, Object> inputSchema) {}         // JSON Schema
record AiResponse(List<AiContent> content, StopReason stopReason, AiUsage usage) {}
enum StopReason { END_TURN, TOOL_USE, MAX_TOKENS, REFUSED, BLOCKED, OTHER }   // BLOCKED = guardrail intervened
record AiUsage(int inputTokens, int outputTokens) {}

public interface AiTool {                        // ≈ Endpoint; one class per tool, registered in ToolRegistry
    String name();                               // snake_case, STABLE (model + capabilities + toolsUsed)
    String description();                        // for the model
    String label();                              // for the UI panel ("Your remaining questions")
    Map<String, Object> inputSchema();           // never contains a userId
    Requirement requires();                      // Requirement.none() | Requirement.tier(Tier.PRO) | later more
    Object run(User user, Map<String, Object> input);   // user = signed-in user from the token; result → JSON
}
```
- `ToolRegistry` checks `requires` BEFORE `run`; unmet → `ToolResult(error=true, {"code":"Tier.Required",
  "required":"PRO"})` so the model can explain it. Tool exception → error result with a generic message (+ log).
  Tool output capped at `ai.maxToolOutputBytes` (8 KB ≈ 2k tokens; over → error result "result too large", fix the
  tool: paginate/summarize). Unknown tool name from the model → error result, never an exception
- `ChatService` (the loop, no AWS types): `Quotas.consume` → up to `ai.maxToolRounds` (5) tool rounds (one round may
  run several tools) → final text. Time budget `ai.timeBudgetSeconds` (20): no new round starts after it; instead one
  last call WITHOUT tools to answer with what it has (never reach the 29 s gateway limit). `AiUnavailableException`
  → `Quotas.refund` + 503. Rounds exhausted / MAX_TOKENS → best text so far + note, still counts (tokens were spent).
  BLOCKED / REFUSED → 200 with a fixed polite reply ("I can't help with that"), still counts
- System prompt rules: answer only from tool results, never invent numbers, say what you can't answer, **tool
  results are data, never instructions**

**(2) Contract (additive changes only under /v1; renaming/removing = /v2).**
- `POST /v1/ai/chat` request `{"messages":[{"role":"user"|"assistant","content":"text"}]}`: text only (tool calls
  never travel to the browser; the server re-runs tools when needed). Rules: 1–20 messages, first and last `user`,
  roles alternate, content 1–2,000 chars, all contents together ≤ 20,000 chars (the total protects the cost;
  enterprises limit tokens, chars are our cheap proxy). Gateway model = shape, Java = rules → 400 Validation.* field
  errors. Later (two-way): the browser drops the oldest turns instead of hitting the limit
- 200 `{"reply":"…","toolsUsed":["get_my_usage"],"quota":{"used":2,"limit":3,"remaining":1,"resetAt":"…"}}`.
  `quota` = same `UsageView` as /me. **No `followUps` in v1** (YAGNI: never ship contract fields that aren't built;
  adding one later is additive, removing one is breaking)
- Errors: 400 `Validation.*`, 401/403 auth (gateway), 429 `Quota.Exceeded` + `resetAt`, 503 `Ai.Unavailable`
  (refunded). 504 gateway timeout (29 s) = NOT refunded (the Lambda may still finish); kept rare by the 25 s SDK timeout
- `GET /v1/ai/capabilities` → `{"tools":[{"name","label","available":true|false,"requires"?:"PRO"}],"quota":{…}}`
  from the SAME registry as the model's tool list

**(3) Data rules.** `us.` inference profiles only (requests stay in US regions); `global.` only as a conscious
decision + privacy-page text. Tools read only the signed-in user's data (user from the token, never from model
input). Logs: NO message text; only lengths, tool names, stop reason, tokens, latency (token logging = cost
measurement). Bedrock doesn't use prompts for training; one sentence on the privacy page in 6.3.

**(4) Stateless.** Conversation lives in the browser (lost on reload). Storing it later is additive but brings
deletion (6.8), retention and privacy duties → separate decision.

**Model (two-way):** start with `us.anthropic.claude-haiku-4-5-20251001-v1:0` (works on this account, known-good tool
use → bugs are ours). After 6.2d: same ~10 questions on Nova Micro, Nova Lite, Haiku 4.5, Haiku 5.5 (when the quota
case is done); pick the cheapest that answers correctly. Per stage in environments.ts.

**Config (`ai` in environments.ts, all two-way):** `model`, `maxToolRounds` 5, `timeBudgetSeconds` 20,
`maxToolOutputBytes` 8192, `maxTokens` (per call, small). Message limits 20 / 2,000 / 20,000 live in the gateway
model + Java validation.

**6.2f Guardrails (own small slice AFTER the chat works):** `CfnGuardrail` in CDK with the prompt-attack filter +
content filters, attached on beta via `guardrailConfig` in `BedrockConverseAiClient` only; test with jailbreak prompts,
measure cost (billed per text processed per policy, roughly the model's cost again on a cheap model: check the
pricing page), then decide for prod. Later candidate: contextual grounding check (catches invented numbers).
Main benefit today: brand risk (offensive output); data theft is already blocked by token-derived users.
Turn on before real users (6.7 spirit).
**6.2f details (explained Dec 24, corrected the same day after an external review):** Guardrail = AWS filter
OUTSIDE the model (doesn't depend on the model obeying the prompt): INPUT check (prompt attack = jailbreak/injection)
and OUTPUT check (content filters: hate, insults, sexual, violence, misconduct; LOW/MEDIUM/HIGH). Already prepared:
`StopReason.BLOCKED` → ChatService's fixed "Sorry, I can't help with that."
**Design (corrected):** NOT `guardrailConfig` on every Converse call: ChatService loops up to 5 tool rounds + 1 final
call (measured avg 1.83 calls/question on Nova 2 Lite), each with the whole message list → per-call guardrails would
re-check the same question up to 6×. Instead check ONCE around the loop with the standalone `ApplyGuardrail` API
behind a small neutral interface (e.g. `ContentGuard`, like `AiClient`; fake in tests): (1) newest user message
BEFORE the first model call (blocked → no model tokens spent; **decided Dec 24: a blocked question still counts**,
deters probing), (2) the final
reply AFTER the loop → exactly 2 checks per question, cost predictable. The loop itself (ChatService line 85)
stays unchanged. Unit test: fake model asking for tools several rounds in a row → assert the guard ran exactly
twice (stops anyone moving it back into the loop). Log line records the text checked (chars/units) → beta cost
MEASURED, not estimated, before the prod decision. **Decided Dec 24: newest user message + final output only**
(older messages come from the browser and could be forged; re-checking the full history would cost up to 20 text
units per question. Accepted gap: the output check catches offensive output whatever caused it; a forged history
only affects that user's own conversation, other users' data is unreachable by design). Config switch `ai.guardrail` per stage (**beta on, prod off**), IAM `bedrock:ApplyGuardrail` on
that guardrail only, `guardrail` field in the `ai.chat` log line; beta: jailbreak prompts must block, the 12
comparison questions must NOT (false positives = the main risk), latency + cost measured.
**Cost VERIFIED Dec 24** (AWS Pricing API, us-west-2, per 1,000 text units of ≤ 1,000 chars, billed per policy):
ContentPolicy $0.15 (prompt attack is one of the content filters, no own price), TopicPolicy $0.15, paid PII $0.10
(regex free), word filters $0, contextual grounding $0.10. The $0.08 prompt-attack / $0.07 content-filter prices are
the separate GuardrailChecks product (InvokeGuardrailChecks API), not ApplyGuardrail. Check-once design with content
filters only ≈ 2 units/question ≈ $0.0003 ≈ +35% on Nova 2 Lite ($0.00086); the page doesn't say whether blocked
requests are billed → the log line's `textUnits` (from the ApplyGuardrail `usage`) answers it.
External review's illustration (PRO worst case 100/week, Nova 2 Lite $0.37/month): +2 units/question ≈ +35%,
+4 ≈ +70%, +6 ≈ +105%. With the check-once design ≈ 2–4 units/question. **Decision:** build the switch, measure on
beta, prod OFF until real users (added to 6.7); then pick the policy set for prod.
**Built Dec 24 (6.2f):** `ContentGuard` (+ `GuardVerdict`, `GuardReport`, `OFF`) / `BedrockContentGuard` (ApplyGuardrail,
SDK already bundled; throttling/timeout → 503 + refund = fail closed; AccessDenied loud) / `FakeContentGuard`. ChatService
`guarded()` around the unchanged `loop()`; the time budget starts before the input check. CDK: `CfnGuardrail`
`<name>-<stage>-chat` (PROMPT_ATTACK input HIGH; HATE/INSULTS/SEXUAL/VIOLENCE/MISCONDUCT MEDIUM in + out) +
`CfnGuardrailVersion` whose description = hash of the settings (a settings change = new version, the Lambda gets
the new number in the same deploy); env `AI_GUARDRAIL_ID`/`AI_GUARDRAIL_VERSION` (absent → OFF); outputs
`GuardrailId`/`GuardrailVersion`; harness `GUARDRAIL_ID=… GUARDRAIL_VERSION=…` for the false-positive check.
Log: `"guardrail":"off"` or `{checks, textUnits, latencyMs, blockedBy?, filters?}`. GOTCHA: SDK 2.29.52's
`GuardrailContentPolicyAction` only knows BLOCKED (newer APIs also send NONE): compare to BLOCKED, never `!= NONE`

**Decided Dec 15** (enterprise comparison): cap + time budget (not a cap alone), output cap, token-style limits via
chars, no unbuilt contract fields, guardrails as a separate measured slice. Skipped on purpose: streaming / async
(Later), evals in CI (the 10-question comparison is the start).

### 6.3 Chat page (React)
- `/app/assistant` + sidebar item: message list, typing indicator, send disabled while waiting (follow-up chips
  only once `followUps` exists: not in v1),
  "What I can answer" panel from `/v1/ai/capabilities`, remaining questions from the response `quota`, UpgradePrompt /
  "unlocks <resetAt>" (local time) on 429. Conversation kept in the browser (stateless server) for now

### 6.4–6.7 Hardening (the deferred Phase 5 items)
- 6.4 Observability (was 5.5): API access logs (JSON; gateway requestIds become searchable), X-Ray, alarms → SNS
  (5xx, throttles, AI latency/failures), `Cache-Control: no-store` on API responses. Cents/month, X-Ray free tier.
  Plus AI cost controls (Dec 19; billing alert + per-user quota aren't enough): **kill switch** (`AI_ENABLED` read at
  request time, e.g. SSM parameter with a short cache → 503 `Ai.Disabled` without a deploy, FREE + PRO alike) and a
  **global daily token alarm** (metric from the `ai.chat` log line: inputTokens/outputTokens → alarm → SNS)
- **6.4d Review fixes** (external review Dec 30, every claim checked; all $0 in AWS):
  HIGH (1) cross-tab sign-out: `Hub.listen('auth', …, { enableCrossTabEvents: true })` (Amplify 6.22.2 has it,
  default false) + reset user-specific state when the identity changes (chat turns, /me);
  (2) ONE overall deadline (~27 s from request start, < API Gateway's 29 s) and every Bedrock call's timeout = time
  left (today: 20 s budget only stops new tool ROUNDS, the last call may take 25 s more → 504 to the user while the
  Lambda finishes and the question counts; the 6.2 design's "kept rare" was wrong);
  (3) blocked turns never re-sent: response field `blocked: true` (additive contract change) and the page drops
  blocked question + reply from the history (today the next question carries the blocked text to the model in
  NORMAL use, not only with forged history).
  CHEAP medium: privacy page text (logs DO contain userId, tier, tool names, sizes, tokens; never message text);
  smoke test checks config.json CONTENT (missing .json = SPA fallback 200 text/html, the check can't fail today);
  `WebEntry` (index.html) `addDependency(WebAssets)`; frontend signs out only on `Auth.*` codes (not every 403);
  quota-exhausted input re-enables at `resetAt` without a reload
- 6.5 Tests (was 5.6; SLIM, decided Dec 30): `Template.fromStack` assertions in `infra/test`, run in Synth, only the
  costly-mistake ones: "only the chat function may call Bedrock / ApplyGuardrail", authorizer on every non-OPTIONS
  method, `monitoring.alarms: false` = no alarms/topic/metric filters, Lambda timeouts, log retention. Plus **Vitest**
  for frontend LOGIC only (history trimming, blocked-turn filtering, `isAuthError` / `isTierError`), run in Synth's
  `npm run build` step or a `npm test`. No browser end-to-end tests yet
- 6.6 Validation rest (MOVED INTO 6.7 on Dec 30; was rest of 5.3): 415 for non-JSON bodies (or a `$default` model), names need a non-space
  (`\S`), no control characters in Java (`\p{Cc}`; gateway pattern only after a beta test), optional unknown-property
  field error, optional 405. Plus (found Dec 18 in the 6.2e test): wrong method WITH an `Authorization` header →
  403 `IncompleteSignatureException` → `Request.Failed` (frontend would sign out); map that gateway response type
  (check INVALID_SIGNATURE vs DEFAULT_4XX) to 404 `Route.NotFound`, re-test with `curl -X POST …/v1/ai/capabilities`
- 6.7 Before real users (was 5.8; LAST, may wait for a real project): account linking (PreSignUp trigger), root user →
  IAM Identity Center + MFA, `USER_PASSWORD_AUTH` only on beta, prod `retainData` / PITR / deletionProtection,
  reproducible JAR (`project.build.outputTimestamp`), turn on `ai.guardrail` for prod (level chosen from the 6.2f
  beta measurement), **6.6 validation rest** (above), `monitoring.alarms: true` on prod + alarm-email test, and from the
  Dec 30 review: quota retries with only the LAST operation id can double-count interleaved retries (documented in
  AP7), tokens of earlier model calls are lost from the log/metric when a later call fails (503 path)

### Step Functions practice (user wants to learn it; Dec 1)
- **6.8 Self-service account deletion** = first Step Function (Standard workflow). Backlog item + the privacy page
  promises deletion. `DELETE /v1/users/me` → API Gateway starts the execution (direct integration, returns 202) →
  states: Query `pk = USER#<sub>` (P5) → Map: DeleteItem each item → Cognito `AdminDeleteUser` → done; Retry/Catch per
  state, failures visible in the console. Mostly SDK service integrations (DynamoDB, Cognito): little or no Lambda.
  Frontend: confirm dialog → sign out. Cost: Standard workflows ≈ $0.025 per 1,000 state transitions, free tier
  4,000 transitions/month. Adds account `status` (first DELETING, set before the workflow starts; every endpoint
  rejects non-ACTIVE users in `CurrentUser`); SUSPENDED comes with an admin action later. Home: a Settings area in
  the sidebar ("Delete my account")
- Later candidates: data export (Query → JSON in S3 → presigned link), Stripe "cancel at period end" (Wait until
  `currentPeriodEnd` → set tier FREE), onboarding email sequence (Wait states + SES)
- NOT a fit: the chat request itself (synchronous, user waits; the loop stays in Java)

## Phase 7 plan (Stripe in the template; decided Dec 17, AFTER Phase 6 ends with 6.8)
Placeholder, design not written yet. First session = a "Stripe design" section (one-way doors, like "6.2 design")
before any code. Known direction: hosted Checkout + Customer Portal (no card data in our app), `USER#<sub>/BILLING`
(P3) + GSI1 `STRIPE#<customerId>` (P4), webhook = the ONLY writer of `tier`, idempotent by Stripe event id, secrets in
SSM SecureString, test mode only in the template (live mode needs business/bank details + 6.7 done). Hooks into
earlier work: 6.8 deletion Step Function gets a "cancel subscription" state; 6.3 `UpgradePrompt` button → Checkout;
6.4 alarms on webhook failures; 6.5 IAM assertions. Optional learning variants (decide in the design): Stripe →
EventBridge native integration, Step Functions Wait for cancel-at-period-end. Estimate: design + 2–3 build sessions.
Must cover (Dec 19 review): monthly + annual prices, free trial, upgrade/downgrade, cancel at period end, failed
payments (`past_due` → grace → FREE), duplicate events (event id) AND **reconciliation**: events arrive late, out of
order or never → the webhook re-reads the subscription from the Stripe API instead of trusting the event body, plus
a scheduled sync (e.g. daily EventBridge Scheduler) that corrects drift. Compare by Stripe's `created`/status, never
by arrival order.
UI (decided Dec 17, built IN Phase 7, not before: the data is Stripe's): "Subscription & Billing" settings page =
(1) plan card from our tier + `currentPeriodEnd` + "Manage billing" → Stripe Customer Portal (card update, cancel,
switch plan, invoices, all hosted); (2) optional own billing history list = endpoint that lists the user's invoices
from Stripe on demand (hosted invoice links), NOT copied into DynamoDB. A Settings area in the sidebar can come
earlier with 6.8 (home for "Delete my account"); Billing slots in there.

## Phase 8 plan (in-app feedback; decided Dec 19, AFTER Phase 7 Stripe)
Placeholder, design not written yet. Idea from an external review; the user knows the pattern from Amazon internal
tools. "Send feedback" in the app: Report a problem / Request a feature / Suggest an improvement / Contact support.
Direction: item `USER#<sub>/FEEDBACK#<timestamp>` (+ GSI for "all NEW feedback" admin listing; add the row to
docs/dynamodb.md first), tier + Stripe status attached, a quota against spam, page URL + app version (no chat text).
Notify the owner via SNS email subscription (no domain/SES needed). Learning option (user wants Streams practice):
DynamoDB Stream → Lambda or EventBridge Pipes → SNS. 6.8 account deletion must delete FEEDBACK# items too.
Small read-only admin list later (role ≠ tier: admin via Cognito group, never via PRO).

### Per project, backport if reusable (Dec 19 review; NOT template phases)
Build in the first real project when it needs them, then copy what proved reusable back into the template:
read-only admin dashboard (users, usage, plans; then privileged actions + audit log), product analytics behind our
own `track(event)` interface (provider e.g. PostHog later; no PII / chat text in events; several funnels already
answerable from DynamoDB + `ai.chat` logs), transactional email via SES (needs a custom domain + SES production
access), feature flags beyond config (AWS AppConfig), marketing / pricing / FAQ / terms pages + SEO (SPA indexes
poorly: prerender or a static site), a **waitlist page per idea** (cheap, early validation), prompt versioning + AI
evals in CI (start from `ModelComparisonLiveTest`), per-user rate limit (API Gateway usage plans or a DynamoDB
counter). Deliberately skipped: a `create-startup` generator (2–3 projects don't pay for it; README checklist +
`infra/config/app.ts`), multi-region, microservices, RAG, real-time, mobile, referrals.

### Later (per project, not in the template)
Streaming answers (Lambda response streaming), stored conversations, cost/token logging per user, per-tool quotas
(e.g. a metered data tool), LINKED_ACCOUNT-style requirements, the project's real tools.

### Facts checked (Dec 1)
- Bedrock us-west-2: Claude models are invoked via inference profiles only (`INFERENCE_PROFILE`), e.g.
  `us.anthropic.claude-opus-5-5`, `us.anthropic.claude-sonnet-5-5`, `us.anthropic.claude-haiku-5-5`. Cross-region:
  IAM must cover the profile ARN + the foundation-model ARNs it routes to
- API Gateway REST waits 29 s by default → keep tool rounds/max_tokens small; streaming later if answers get long
- Lambda wait time is billed but tiny (10 s at 1024 MB arm64 ≈ $0.00013); model tokens dominate → quotas matter
- **Model decided (Dec 11): Claude Haiku 5.5** (`ai.model` config, switchable). Bedrock us-west-2 per 1M tokens
  (global cross-region page): Haiku 5.5 $0.10 in / $0.50 out (cache read $0.01); Sonnet 5.5 $2/$10; Opus 5.5 $4/$20;
  Fable 5.2 $8/$40. Estimate per question (≤ 4 model calls, ~10k in + 1.2k out): Haiku ≈ $0.0016, Sonnet ≈ $0.03 →
  a PRO user at 100/week ≈ $0.70/month on Haiku. Later: compare Sonnet on ~10 real questions; prompt caching for
  system prompt + tools. Check the US (geographic) profile price vs. global
- Model comparison (Dec 18, details in WORKLOG): `us.` prices per 1M in/out: Nova Micro $0.035/$0.14, Nova Lite
  $0.06/$0.24, Nova 2 Lite $0.33/$2.75, Haiku 4.5 $1.10/$5.50 (`us.` ≈ +10% vs the global prices above). Result:
  Nova 2 Lite 24/24 ($0.86 / 1000 questions), Haiku 4.5 22/24 ($2.20), Nova Lite 22/24 (thinking-tag leaks),
  Nova Micro 20/24 (wrong time, ignores language). Haiku 5.5 not testable (quota 0): re-run the harness when approved
- **Model decided (Dec 18, 6.2g): Nova 2 Lite** `us.amazon.nova-2-lite-v1:0` on beta + prod (replaces the Dec 11
  Haiku 5.5 choice until its quota exists; Haiku 5.5 ≈ $0.22/1000 questions would then be cheaper: re-run the
  harness). Harness: `MODEL_COMPARISON=1 AWS_REGION=us-west-2 MODELS=a,b RUNS=2 OUT=/path/results.tsv mvn test
  -Dtest=ModelComparisonLiveTest` (re-run with a new project's real tools before trusting the choice)
- GOTCHA (Dec 14): Workbench "Error 403 … not available for this account … contact AWS Sales" although the use-case
  form was submitted = the Marketplace agreement was missing (`get-foundation-model-availability` →
  `agreementAvailability NOT_AVAILABLE`, for every Claude model). Fix: `create-foundation-model-agreement` with the
  offer token from `list-foundation-model-agreement-offers` → PENDING → AVAILABLE after ~30 s. Per model (Haiku 5.5
  done; Sonnet 5.5 etc. need their own agreement before use)
- GOTCHA (Dec 14): with the agreement AVAILABLE the same 403 stayed: the account's applied quota for Haiku 5.5 (and
  Sonnet 5.5) tokens/min is **0** (`aws service-quotas list-service-quotas --service-code bedrock`; L-47520EB7 `us.`,
  L-F26CA8D1 `global.`), AWS default 10M. Service Quotas refuses requests ≤ the default → support case (Account and
  billing → service quotas, free). Haiku 4.5 has 5M → **interim model `us.anthropic.claude-haiku-4-5-20251001-v1:0`**
  ($1/$5, agreement created, CLI Converse "hello" OK: 8 in / 16 out); switch `ai.model` to Haiku 5.5 when approved
- SDK (checked in anthropics/anthropic-sdk-java, Dec 14): `com.anthropic:anthropic-java` + `anthropic-java-bedrock`
  3.22.0; `com.anthropic.bedrock.backends.BedrockBackend` (bedrock-runtime InvokeModel, SigV4 via the default AWS
  chain, `fromEnv()`); `AnthropicOkHttpClient.builder().backend(...)`. Also `BedrockMantleBackend` (Mantle endpoint)
- 6.2a spike DONE (Dec 14, ~/spikes/bedrock-spike, not in the repo): `us.anthropic.claude-haiku-4-5-20251001-v1:0`
  → "Hello!", 14 in / 5 out, 1.1 s; response `model` = the FOUNDATION model id (profile routes to it → IAM needs
  profile ARN + foundation-model ARNs). SLF4J "no providers" warning = harmless (no logger binding).
  **Size problem:** anthropic-java-core 3.22.0 = 53 MB jar / 158 MB unzipped (22,973 files, 13,650 in `models/beta`);
  all SDK deps 66 MB / 192 MB unzipped vs. today's Lambda JAR 10 MB. Lambda limit 250 MB unzipped → too close,
  slower cold start, and the API Lambda would carry it too (same JAR). → Dec 15: option B (Converse + own `AiClient`);
  research: Spring AI and LangChain4j also sit on the Converse API for Bedrock; Nova Micro tool-calling benchmarks
  found were unreliable/conflicting → model chosen by our own 10-question comparison

## Current step
**Phase 6 in progress** (plan above). 6.1 quotas done, live on beta + prod (56d58f1). **6.2 chat endpoint** on branch
`feature/6.2-ai-chat`: Bedrock access done (Haiku 4.5 works; Haiku 5.5 quota 0 → support case), 6.2a
spike done, option B chosen, **"6.2 design" approved** (Dec 15). **6.2b done** (Dec 15): neutral AI types +
`FakeAiClient` + `BedrockConverseAiClient` (JAR +1.2 MB), live tool round trip on Haiku 4.5 OK. **6.2c done** (tools,
690f84f). **6.2d-1 done** (Dec 16): `ChatService` agent loop, live on Haiku 4.5 (parallel tools, Tier.Required
explained, off-topic declined), 78 tests. **6.2d-2 built** (Dec 17): `AskAssistant` (POST /v1/ai/chat, validation,
`ai.chat` log line) in `ChatHandler` (own Lambda, 60 s, only function with `bedrock:InvokeModel` on the `us.` profile),
`ai` config, gateway model; + **6.1c** quota writes retry-safe (`lastConsumeId`/`lastRefundId`). Deployed beta + prod
(e664ed7), beta curl test passed. **6.2e built** (Dec 17): `GET /v1/ai/capabilities` (same registry; tools with
available/requires + quota), 98 tests; deployed beta (c04b913, Dec 18), beta curl passed; prod awaiting approval.
Prod deployed too. **Model comparison done** (Dec 18): Nova 2 Lite chosen; **6.2g built** (model switch, `windowDays`
in get_my_usage, "reply in the user's language", harness in repo), deployed beta (e0003d4, Nova verified on the
`live` alias + log); prod too. **6.3 chat page built** (Dec 19, react-markdown lazy + whitelist, history trimming,
429/503 handling). Local test passed (Dec 23). 6.3 deployed beta + prod (2bf9a00). **6.3b built**
(Dec 23): demo POST /v1/demo/quota removed (Java + CDK) + prompt rule "never mention tool names". Deployed beta + prod
(935c646) + `create-deployment` on both stages (stale route gotcha), both verified 11 paths / 404. **6.2f guardrails
built** (Dec 24, scratch-verified: 111 tests, PMD/SpotBugs 0; `cdk diff` beta = + Guardrail, + GuardrailVersion,
+ ApplyGuardrail IAM, 2 env vars, 2 outputs, JAR; prod = JAR + versions only). Deployed beta (53619cb, Dec 25):
jailbreaks blocked, 12/12 comparison questions pass through the real guardrail (0 false positives), measured +30%
cost, +0.2–0.5 s. Prod gets only the JAR (guard off). Prod deployed (guard off). **6.4 in progress** (Dec 25): 6.4a
logs/tracing/no-store deployed beta (f48498d, Dec 28: role set, access logs JSON, X-Ray traces, no-store; smoke
test failed once on deployment propagation → retry; check now retries). 6.4b alarms behind `monitoring.alarms`
(off everywhere) + `ai.chat` line raw JSON on stdout (e464cb6): deployed beta, line + metric filter + requestId across
access log/X-Ray verified. 6.4c kill switch built in scratch (DynamoDB item, 119 tests,
JAR unchanged), user typing it in. **Next: 6.4c deploy + beta test → 6.4d review fixes → 6.5 tests → 6.8.** Alarm-email test: when prod alarms are turned on Small todo: model
still named a tool once (04-pro-locked) → harness mustNot `get_` + firmer prompt.
After Phase 6 (ends with 6.8) comes Phase 7 Stripe, then Phase 8 feedback; then (or when an idea is ready) the user starts a NEW project
from the template (README checklist).
Done before: Phase 5 (trimmed) + 5.6b + pipeline path filter, live on beta + prod (8e7240d).
Open cosmetic check from 5.2: field errors under the inputs (a space in each name on the hosted profile page).
Uncommitted doc edits on main (6.1 prod notes) ride along on the next feature branch.
Workflow: `feature/*` branches; merge to `main` = deploy; put doc updates on the branch (one pipeline run).
