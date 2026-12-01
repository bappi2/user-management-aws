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
- Tutorial (4.3d): `tutorialVersion` number on PROFILE (not written at insert: missing = 0; insert Map.of is at its
  10-pair max). GET /me returns it; PUT /v1/users/me/tutorial `{"version": n}` (model: integer ≥ 1; Java `atLeast`)
  → 204. One conditional UpdateItem `attribute_exists(pk) AND (attribute_not_exists(tutorialVersion) OR
  tutorialVersion < :v)` (atomic, no read-compare-write race) + `ReturnValuesOnConditionCheckFailure.ALL_OLD`:
  old item present → lower/equal = no-op 204; no item → 404
- GOTCHA: removing a REST API route via CDK can leave it live in the stage (Deployment snapshot is taken before
  CFN cleanup deletes the old Method). After removing routes, verify the stage with
  `aws apigateway get-export --stage-name <stage> --export-type oas30` and `create-deployment` if needed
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
DEFERRED (do in the new project when needed): 5.5, 5.6, 5.8 (5.6b done Dec 1) (5.8 before real users), and the rest of 5.3.
- 5.1 Cleanup (17–19): dead/commented code, unused imports/emailPk, outdated javadocs; `requireUser` helper for
  find-or-404 (GetUserProfile, GetMe, GetProDemo); PostConfirmation null checks with a readable log line
- 5.2 Errors (1–5): docs/errors.md code list; Problem Details with readable `title` + `code` + `requestId`
  (API Gateway `getRequestContext().getRequestId()` = `$context.requestId`); FieldError(field, code, message) with
  JSON names; problem+json templates on DEFAULT_4XX/5XX (429/504/413). Java + gateway + api.ts in ONE branch
  (frontend switches from `title` to `code`, e.g. isTierError). Optional 405 (6)
- 5.3 SLIM Validation (7): maxLength 100 on names (gateway model + Java `maxLength`). DEFERRED rest (8–11): 415 for
  non-JSON bodies, pattern `\S`, control chars in Java (`\p{Cc}` in a gateway model: test on beta first),
  optional unknown-property field error
- 5.4 docs/dynamodb.md: access-pattern tables + the 10 rules, linked from CLAUDE.md (P1 tutorial already built).
  Claude writes it; rides on the 5.3 branch (one pipeline run)
- 5.5 (DEFERRED) Observability (13–14): API access logs (JSON), X-Ray, alarms → SNS; `Cache-Control: no-store` on API responses
- 5.6 (DEFERRED) Infra tests (15): Template.fromStack assertions (retention, IAM actions, authorizer on every method, CORS)
- 5.6b ✅ (Dec 1) Code quality (user's request): SpotBugs + FindSecBugs as a Maven plugin (free, gates `mvn package` like PMD);
  SonarQube (user has used it before): SonarQube Cloud is free for PUBLIC repos only, self-hosted needs a server
  (cost) → check repo visibility first. PMD (dead code, small ruleset) is added in 5.1
- 5.7 Template (12, 16): `appName` in config for every name, OpenAPI export, "New project" checklist in README.
  LAST step of Phase 5. Existing resource names must stay identical for this project (`cdk diff`: no replacement of
  table / user pool / bucket / distribution)
- 5.8 (DEFERRED, before real users) account linking, root user → Identity Center, USER_PASSWORD_AUTH only on beta (20),
  retainData/PITR/deletionProtection on prod (21), reproducible JAR (22)
Already done from the review: frontend 403 Tier.Required fix (4.4a), tutorialVersion P1 (4.3d)

## Current step
**Phase 5 done** (trimmed scope: 5.1, 5.2, 5.3 slim, 5.4, 5.7), live on beta + prod (7585eda). Extra (Dec 1):
5.6b + pipeline path filter (SpotBugs gate, SonarQube Cloud, Jackson 2.23.0, docs-only pushes skip the pipeline):
live on beta + prod (8e7240d), filter verified by a docs-only push. The template is ready: the user starts a NEW project from it (README checklist). Deferred items (5.5, 5.6,
5.8, rest of 5.3, hardening backlog) are done in the new project when needed. Open cosmetic check from 5.2:
field errors under the inputs (a space in each name on the hosted profile page).
Uncommitted doc edits on main (scope decision) ride along on the next feature branch.
Workflow: `feature/*` branches; merge to `main` = deploy; put doc updates on the branch (one pipeline run).
