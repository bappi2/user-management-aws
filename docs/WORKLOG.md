# Work Log: user-management-aws

A review log of what was built, how, what went wrong, and what was learned.
Current decisions and next step live in [CLAUDE.md](../CLAUDE.md); this file is the history.

---

## Timeline (commits)

| Commit | Phase | Summary |
|---|---|---|
| `626ed9c` | 1.2 | CDK app with stage config and DynamoDB single-table |
| `af7ebc8` | 1.3 | Placeholder Node Lambda + REST API `/v1/users` (register, profile) |
| `2d30f1d` | | Add CLAUDE.md, remove `cdk init` example files |
| `90622c1` | | Track placeholder Lambda source (`!lambda/**/*.js` gitignore exception) |
| `5b28f9e` | 1.3b | API Gateway request validation (Evently rules) + Problem Details gateway response |
| `86bbed0` | | Validate `USER_MGMT_ACCOUNT` format (12 digits) |
| `38fc803` | 1.4 | Java 21 Lambda (router, 3 endpoints, DynamoDB repository, tests), arm64, SnapStart + priming |
| `9d2d111` | | Remove placeholder Lambda and its gitignore exception |
| `1155a8b` | 1.5 | Cognito User Pool + authorizer, sign-up via Cognito + PostConfirmation trigger, `/register` removed, IAM narrowed |
| `35d8779`, `170bf1b` | | Work log, architecture diagram, link from CLAUDE.md |
| `31c5564` | 2.1 | Vite + React + TypeScript app shell in `apps/web` |
| `62986b4` | 2.2 | CORS (preflight, Lambda origin echo, gateway responses) + frontend config from stack outputs |
| `c959d1e` | 2.3 | Amplify auth: sign up, confirm code, sign in (SRP), sign out |
| `c507fc1` | 2.4 | Profile page: GET/PUT with ID token, Problem Details errors, session-expired handling |
| `29450fe` | 2.5 | S3 + CloudFront hosting (OAC, security headers, cache rules, SPA fallback) + runtime `config.json` |
| `7e64e44` | | Docs: Phase 2 decisions, work log, architecture diagram |
| `8918add`, `f566ae8` | 3.0 | Diagram: pipeline planned (two accounts drafted, then single account) |
| `bca92a4` | 3.2 | `UserManagementStage` wraps the stack (pipeline-ready) |
| `1abf593` | 3.3 | CDK pipeline: GitHub source, synth React + Java + CDK, beta stage |
| `6953e62` | 3.4 | Post-deploy smoke test for beta |
| `b1427a2` | 3.5 | Manual approval + prod stage with smoke test |

---

## Setup (before Phase 1.2)

- Tools: Node 26, npm 11, CDK CLI 2.1148, AWS CLI 2, JDK 27 (Homebrew), Maven 3.9.16
- AWS account 456423665721, region **us-west-2**; CDK already bootstrapped there (`CDKToolkit` stack)
- The original brief said us-east-1 by mistake; corrected to us-west-2 to match the bootstrap and code
- Repo pushed to GitHub (`origin` = HTTPS remote). Repo turned out to be **public**, so account-ID exposure was discussed
  (an account ID isn't a secret, but it was moved to an env var anyway)

---

## Phase 1.2: CDK app + DynamoDB table

**Goal:** `cdk init`, config files, a stack with the pk/sk table; deploy beta, test, destroy.

**What was done**
- `npx cdk init app --language typescript` in `infra/`
- `infra/config/types.ts` (`Stage`, `StageConfig`) + `infra/config/environments.ts` (`STAGES: Record<Stage, StageConfig>`)
- `infra/lib/user-management-stack.ts` with `dynamodb.TableV2`: `usermanagement-${stage}`, pk/sk, GSI1, on-demand,
  `RemovalPolicy.DESTROY`
- `infra/bin/infra.ts` loops over stages → `UserManagement-beta`, `UserManagement-prod`; tags Project/Developer/ManagedBy/Stage
- Compared with the old project's `stack-config-types.ts` (bappi2/cdk-ts-api-gateway): kept the per-stage config pattern
  and borrowed its nested per-resource settings (`lambda: {...}`, `api: {...}`) later

**Results**
- `cdk synth` → `AWS::DynamoDB::GlobalTable` (TableV2 is built on global tables), `DeletionPolicy: Delete`, tags on the replica
- Deployed, `put-item` / `get-item` worked, GSI1 query by `EMAIL#...` worked (sparse index), destroyed → `ResourceNotFoundException`

**Problems and fixes**
- `npm warn install-scripts`: npm 11 blocks install scripts until approved; the binaries worked without approving anything
- `zsh: command not found: #`: zsh treats pasted `#` comments as commands → fixed later with `setopt interactivecomments`
- Example files `lib/infra-stack.ts` / `test/infra.test.ts` were committed by accident and removed in a later commit

**Lessons**
- `synth` is local; `diff` uses a change set; `deploy`/`destroy` change AWS. Always name the stack.
- **Logical IDs must stay stable** (renaming a construct ID → CloudFormation replaces the resource and its data)
- Single-table: generic pk/sk, sparse GSI, `query` not `scan`; `Count` vs `ScannedCount`
- Check commits with `git show --stat HEAD`; a clean `git status` doesn't prove a file was committed

---

## Phase 1.3: Placeholder Lambda + API Gateway

**Goal:** prove the API Gateway → Lambda → IAM wiring before Java.

**Design input:** reviewed Evently (bappi2/evently7, Users module): `RegisterUser` (anonymous), `GetUserProfile` and
`UpdateUserProfile` (user ID from JWT claims, no `{id}` in the URL → no IDOR), Problem Details errors.
Routes chosen: `POST /v1/users/register`, `GET/PUT /v1/users/profile`.

**What was done**
- Config: `lambda: { memorySize, timeoutSeconds }`, `api: { throttleRateLimit, throttleBurstLimit }`
- `infra/lambda/placeholder/index.js` (plain JS router, Problem Details errors), `Code.fromAsset`
- Own `LogGroup` (1-week retention, destroyed with stack), `TABLE_NAME` env var, `grantReadWriteData`
- `RestApi` with stage = `config.stage`, throttling, `LambdaIntegration` (proxy)
- Discussed JS vs TS for the placeholder: plain JS (A), `tsc` → dist (B, the old project's approach), `NodejsFunction` (C).
  Chose A because the file is throwaway.

**Results**
- All routes worked; unknown routes → API Gateway `403 "Missing Authentication Token"` (Lambda never invoked)
- Logs: cold start `Init 202 ms`, warm 2–3 ms, 73 MB used

**Problems and fixes**
- Tested old CRUD routes against new routes → all 403 (wrong paths, not a bug)
- **`index.js` was not committed**: cdk init's `.gitignore` has `*.js` → added `!lambda/**/*.js`
- The first `.gitignore` edit wasn't saved → used `sed -i ''` instead
- Earlier a `.zshrc` line merge broke things (see 1.3b)

**Lessons**
- Proxy integration contract: `{statusCode, headers, body(string)}`; a wrong shape → 502
- `event.resource` = route template (stable router key)
- API Gateway's "Missing Authentication Token" usually means "no such route"
- Two request IDs (API Gateway vs Lambda) → log both for correlation

---

## Phase 1.3b: Request validation

**Goal:** reject bad requests at the edge, like the old project's validators.

**What was done**
- `api.addRequestValidator` (body only), models `RegisterUserRequest` (required fields, email pattern, password ≥ 6,
  `additionalProperties: false`) and `UpdateUserProfileRequest`
- `addGatewayResponse(BAD_REQUEST_BODY)` → Problem Details (`$context.error.messageString`)

**Results**
- Valid → Lambda 200; missing field / extra field → 400 Problem Details; logs showed **only 1 Lambda invocation**

**Problems and fixes**
- `There is already a Construct with name 'GET' in ... [profile]`: new methods added without deleting the old ones
- **Account ID became `456423665721setopt`**: `.zshrc` had no trailing newline, so `echo ... >> ~/.zshrc` merged
  two lines → split them; `environments.ts` guard now checks `/^\d{12}$/`
- The beta stack was nearly left running → checked and destroyed

**Lessons**
- Edge validation = cheap shape checks; Java = authoritative rules (defense in depth)
- Validate config format, not just presence
- Read stack traces from the first line that points at *your* file

---

## Phase 1.4: Java Lambda (services/user-api)

### 1.4a: Maven project, router, endpoints, tests
- `pom.xml`: `maven.compiler.release 21` (JDK 27 builds Java 21 bytecode), AWS SDK BOM, lambda-java-core/events,
  DynamoDB with Apache/Netty excluded + `url-connection-client`, Jackson, JUnit; shade plugin → `target/user-api.jar`
- `http/`: `ProblemDetails`, `ApiException`, `Json`, `HttpResponses`, `Validation`, `RequestIdentity` (fail closed → 401)
- `users/`: `User`, `UserRepository`, `RegisterUser`, `GetUserProfile`, `UpdateUserProfile` (Evently file names)
- `ApiHandler` (router, catches `ApiException` vs unexpected errors), `Endpoint` (≈ `IEndpoint`)
- Tests: `InMemoryUserRepository`, `ApiHandlerTest` → **8 tests passed**; JAR 9.9 MB, bytecode major 65 (Java 21),
  no JUnit/Apache/Netty inside

### Side discussions
- **Spring Boot on Lambda:** possible (Serverless Java Container / Spring Cloud Function) but slow cold starts;
  plain Java chosen for learning; Micronaut/Quarkus as lighter options
- **Best practices review:** applied (init outside the handler, small deps, least privilege, no leaked errors, log
  retention); added later (arm64, SDK timeouts, LambdaLogger, tiered compilation, SnapStart); backlog (Powertools)
- **HTTPS:** already HTTPS-only (execute-api, SDK → DynamoDB); a custom domain + ACM is optional, planned with the frontend

### 1.4b: DynamoDB repository
- `DynamoDbUserRepository`: register = `TransactWriteItems` (`USER#id/PROFILE` + `EMAIL#email/EMAIL`, both
  `attribute_not_exists`), `GetItem` with consistent read, `UpdateItem` with `attribute_exists`
- `AwsClients`: explicit region, `DefaultCredentialsProvider` (SnapStart-safe), url-connection client, timeouts 3 s / 1 s
- `ApiHandler` no-arg constructor (Lambda) + `requireEnv`; `log(context, ...)` via LambdaLogger (multi-line safe)

### 1.4c: Deploy the JAR
- Stack: `JAVA_21`, `ARM_64`, handler `com.usermanagement.api.ApiHandler::handleRequest`, `Code.fromAsset(jar)`,
  1024 MB, `JAVA_TOOL_OPTIONS=-XX:+TieredCompilation -XX:TieredStopAtLevel=1`, `LoggingFormat.JSON`
- Placeholder removed
- Reviewed the IAM diff (invoke permissions per method + test-invoke-stage; `grantReadWriteData` wider than needed)
- Results: register 200, duplicate email (different case) 409, scan showed both items, `lambda invoke` with fake claims
  for GET/PUT profile, update confirmed in DynamoDB
- **Cold start:** init 1318 ms + first request 2260 ms (lazy class loading, TLS, credentials); warm 4–100 ms

### 1.4d: SnapStart
- Log levels (`LogLevel.INFO/ERROR`), CRaC priming (`beforeCheckpoint` → read-only GET profile), `org-crac` dependency
- `snapStart: ON_PUBLISHED_VERSIONS`, `lambda.Alias('live', currentVersion)`, integration → alias

| Run (5 parallel cold starts) | Startup | First request | Billed | Client |
|---|---|---|---|---|
| No SnapStart | init ~1250 ms | ~2200 ms | ~3450 ms | ~4.4 s |
| SnapStart, no priming | restore 795 ms | 3662 ms | 3890 ms | ~3.6 s |
| SnapStart + priming | restore ~850 ms | ~1500 ms | ~1800 ms | ~3.0 s |

**Problems and fixes**
- 5× 500 right after deploy: tested **while the deploy was still running** (alias/permissions switching)
- Priming didn't run: `Core.getGlobalContext().register(this)` was missing; logs had no priming line
- Edit not saved → rebuilt unchanged code and skipped the deploy
- zsh `$RANDOM` in `( ... )` subshells repeats values → duplicate emails → 409; switched to `uuidgen`
- Placeholder cleanup commands skipped → separate cleanup commit

**Lessons**
- SnapStart needs published versions → alias; code before the snapshot runs once (priming must be read-only)
- Without priming, SnapStart can be worse for SDK-heavy Java
- Wait for ✅ before testing; production uses gradual (canary) deploys

---

## Phase 1.5: Cognito

### 1.5a: User Pool + authorizer
- `UserPool`: email sign-in, case-insensitive, required `given_name`/`family_name` (immutable after creation),
  password policy 8+ upper/lower/digit, EMAIL_ONLY recovery
- App client: no secret, SRP + USER_PASSWORD (CLI testing), `preventUserExistenceErrors`, 1 h tokens
- `CognitoUserPoolsAuthorizer` on GET/PUT `/profile`; gateway responses UNAUTHORIZED (401) and ACCESS_DENIED (403)
- Tests: no token → 401 (gateway); `admin-create-user` + `admin-set-user-password`; `initiate-auth` → ID token;
  decoded JWT (`sub`, `iss`, `aud`, `token_use: id`, 1 h expiry); valid token → **404 Users.NotFound** (auth works,
  no profile yet); tampered token → **403** (not 401 as first predicted)

### 1.5b: Registration design decision
- **Option A** (through the API, like Evently: Lambda → AdminCreateUser + DynamoDB) vs
  **Option B** (Cognito SignUp + ConfirmSignUp, PostConfirmation trigger writes the profile)
- **Chose B:** password never touches our code, built-in email verification, no two-system write problem,
  fits Amplify/React

### 1.5b: Implementation
- Java: `RegisterUser` deleted; `PostConfirmationHandler` (only `PostConfirmation_ConfirmSignUp`, returns the event,
  read-only priming); `insert` = `PutItem` + `attribute_not_exists` (idempotent); `EMAIL#` item removed (Cognito owns
  uniqueness); `AwsClients` public + shared `requireEnv`; **11 tests**
- CDK: self sign-up + email code; shared `javaFunctionProps`; trigger function (5 s timeout, SnapStart, alias,
  `addTrigger`); IAM narrowed (API: GetItem + UpdateItem; trigger: PutItem + GetItem); `/register` route + model removed
- **End-to-end:** sign-up → emailed code → confirm → profile `USER#<sub>` created → sign-in → GET 200 → PUT 204 → GET
  shows the update. Trigger: restore 796 ms + 1054 ms (1.3 s billed, under the 5 s limit)

**Problems and fixes**
- `RegisterUser.java` was commented out (`/* ... */`) instead of deleted → "file does not contain class"
- `ApiHandler` constructor lost its `AwsClients.dynamoDb()` argument → "argument lists differ in length"
- **Removed `/register` still returned 500:** the Deployment snapshot was taken before CloudFormation's cleanup deleted
  the old Method. Confirmed with `get-export` on the stage; fixed with `aws apigateway create-deployment`;
  needed a few seconds to propagate
- Side finding: request models are per Content-Type; `curl -d` without a JSON header skipped validation

---

## Phase 2: React frontend

### 2.1: App shell
- `npm create vite@latest web -- --template react-ts` in `apps/` (create-vite 9; chose **ESLint** over Oxlint for the
  `react-hooks` rules); React 19.3, Vite 8.3, TypeScript 6.0, ESLint 10
- Replaced the starter with a shell: `type Page` union, `useState`, props, `className`
- Learned: component, JSX, state, props, single-page app, hashed file names in `dist/` (safe long caching)
- `npm audit` reported moderate issues: all one `minimatch` DoS via `typescript-eslint` (lint only, never shipped);
  npm's "fix" was a **downgrade** → did NOT run `npm audit fix --force`

### 2.2: CORS + frontend config
- CORS needed from **three** response sources: API Gateway preflight (`defaultCorsPreflightOptions`), the Java Lambda
  (`ApiHandler.withCors` echoes allowed `Origin` + `Vary: Origin`), and gateway error responses (`*`, incl. new
  `DEFAULT_4XX` / `DEFAULT_5XX`)
- Config: `web.allowedOrigins` per stage; `ALLOWED_ORIGINS` env var on the API function only (spread
  `...javaFunctionProps.environment` so shared vars aren't replaced)
- `scripts/env-from-stack.sh` writes `.env.local` (ignored via `*.local`) from stack outputs; `vite-env.d.ts` types the
  `VITE_*` vars; `config.ts` fails fast on missing values
- Results: preflight 204 with the origin, gateway 401 with `*`, browser `fetch` read the 401 Problem Details

**Problems and fixes**
- `cannot find symbol: parseOrigins`: helpers not added yet
- Two methods named `handleRequest` (public + private) → renamed the old one to `route()` (access modifier doesn't
  make a different method)
- `mvn package` failed but `cdk deploy` ran anyway (chained without `&&`) → would have deployed the old JAR
- Console snippet used `import.meta` → `SyntaxError` (only valid inside modules); used a plain URL instead
- Red `GET ... 401` line in the console is just Chrome logging a failed status, not a CORS error

### 2.3: Amplify auth (option A chosen over hosted UI / low-level SDK)
- `npm install aws-amplify`; `auth.ts` → `Amplify.configure` with our pool + client (no Amplify CLI/backend)
- Components: `SignUpForm`, `ConfirmSignUpForm`, `SignInForm`, `SignedIn`; `App.tsx` view = discriminated union
- Learned: controlled inputs, `preventDefault`, `busy` state, `useEffect` + cleanup (`active` flag, StrictMode
  double-mount), fragments, `type` imports (`verbatimModuleSyntax`), `nextStep.signInStep` (`CONFIRM_SIGN_UP`)
- Verified: Network tab shows `USER_SRP_AUTH` + `PASSWORD_VERIFIER`, **password not in the payload**; session survives
  reload (tokens in localStorage); trigger created `USER#<sub>`
- Bundle grew 220 KB → 354 KB (106 KB gzipped) with Amplify auth

### 2.4: Profile page
- `api.ts`: `fetchAuthSession()` before each call (auto-refresh), raw ID token in `Authorization`,
  `new URL('v1/users/profile', apiUrl)` (no leading slash keeps `/beta/`), `ApiError` with Problem Details,
  `isAuthError` = 401 or 403
- `ProfilePage.tsx`: load once, save + read back, field errors list, session expired → sign out with message
- Two validation layers visible in one form: empty name → API Gateway model 400; single space → Java `notBlank`
  with per-field `errors[]`
- Verified: DynamoDB `updatedAt` changed; logs showed the PUT followed by a GET

**Problems and fixes**
- `npm run build` in the repo root → `ENOENT package.json` (run npm in `apps/web`)
- Several GETs in the logs: one per page load / sign-in, plus StrictMode mounting twice in dev

### 2.5: S3 + CloudFront hosting
- Private bucket (`BLOCK_ALL`, `enforceSSL`, `autoDeleteObjects`) + CloudFront with **Origin Access Control**
- `ResponseHeadersPolicy`: HSTS, CSP, `X-Frame-Options: DENY`, nosniff, referrer policy
- Two `BucketDeployment`s: hashed assets cached 1 year (`immutable`); `index.html` + `config.json` `no-cache` and
  invalidated on deploy
- **Runtime config:** CDK writes `/config.json` with deploy-time values (`Source.jsonData`), app loads it in
  `loadConfig()` before configuring Amplify → same `dist/` for every stage (solves the build-vs-deploy chicken-and-egg)
- CORS origins = localhost + CloudFront URL token (CDK renders exact-match checks for extra origins)
- Verified: `no-cache` on entry files, `max-age=31536000, immutable` on JS, security headers present, http → 301,
  direct S3 → 403, SPA fallback 200, preflight from the CloudFront origin 204, `ALLOWED_ORIGINS` resolved
- `npm run preview` locally shows "Could not load /config.json": proof the production build reads config at runtime
- First deploy ~5 min (new distribution); destroys are slower now (CloudFront must disable first)

---

## Phase 3: CDK pipeline

Goal: `git push` builds React + Java, deploys beta, smoke-tests it, waits for approval, deploys prod.

### 3.0: Where the pipeline lives, how many accounts
- **Pipeline in `infra/`, not `platform/`:** CDK Pipelines deploys `Stage` objects, so the pipeline and the stacks
  must be in the same CDK app. A separate app importing `../infra/lib` would load two copies of `aws-cdk-lib`
- **Accounts:** discussed the AWS best practice (management / tooling / beta / prod), then a two-account
  compromise (current account = pipeline + beta, new prod account). `aws organizations list-accounts` →
  `AWSOrganizationsNotInUseException` (no org yet). Decision: **stay in one account while learning**; the diagram was
  redrawn for a single account. Later path is in CLAUDE.md (bootstrap `--trust`, `crossAccountKeys: true`)

### 3.1: GitHub connection
- Console → CodePipeline → Settings → Connections → GitHub → install the AWS Connector app on this repo only
- `aws codeconnections list-connections` → `user-management-github` **AVAILABLE**
- The ARN isn't secret; `infra/config/pipeline.ts` builds it from the account variable (no account ID in code)

### 3.2: Stage refactor
- `infra/lib/user-management-stage.ts`: `UserManagementStage extends Stage`, creates the stack with
  `stackName: UserManagement-${stage}` (without it CDK would create a NEW stack named after the path) + tags
- `cdk list` → `beta/UserManagement (UserManagement-beta)`
- **Problem:** `cdk diff` showed `[-]`/`[+]` on 4 Lambda permissions + the API Deployment, and `[~]` on the CloudFront
  origin Id and bucket tags. I had said "any `[-]`/`[+]` is bad", which was too strict. **Cause:** these names are
  built from the full construct path (`UserManagementbetaApi…` → `betaUserManagementApi…`). **Fix:** none needed;
  nothing stateful is replaced. Real rule: red flag only if table / user pool / bucket / distribution is replaced
- Deployed from the laptop (116 s) so a refactor problem couldn't be confused with a pipeline problem.
  Smoke-checked: web 200, config.json 200, api 401, preflight 204; URLs unchanged
- CLI shows outputs as `betaUserManagement060CF9C8.ApiUrl`: only the display name; CFN output keys are unchanged,
  so `env-from-stack.sh` still works

### 3.3: Pipeline stack
- `infra/lib/pipeline-stack.ts`: `CodePipelineSource.connection`, `CodePipeline` (V2, `crossAccountKeys: false`),
  `ShellStep('Synth')` with subshell commands for npm / Maven / cdk synth, `primaryOutputDirectory: infra/cdk.out`,
  `synthCodeBuildDefaults` with STANDARD_7_0 + `runtime-versions` nodejs 22 / corretto21, `env: USER_MGMT_ACCOUNT`
- `bin/infra.ts` now creates only `UserManagement-Pipeline`; beta lives inside it
- The construct path changed once more (`UserManagement-Pipeline/beta/…`): same harmless diff as 3.2 (I should have
  warned about it in 3.2)
- **Problem:** `get-pipeline-state` → `PipelineNotFoundException`. **Cause:** files not yet committed, local `main` 3 commits
  ahead, `cdk deploy` not run. **Fix:** commit + push first (`git status -sb` with no "ahead"), then deploy
- `npx cdk deploy UserManagement-Pipeline` (64 s, IAM approval prompt). First run succeeded on its own:
  Source → Synth (`vite build`, **Tests run: 13, Failures: 0**, `BUILD SUCCESS`; ~3 min) → SelfMutate (no change) →
  Assets (7: JAR, dist/, index.html + config.json, helper Lambdas) → beta. Smoke checks unchanged

### 3.4: Beta smoke test + self-mutation
- Stack keeps `public readonly webUrl/apiUrl: CfnOutput` (same construct IDs → no template change)
- `pipeline.addStage(beta, { post: [ShellStep('SmokeTest', { envFromCfnOutputs, commands }) ] })`; each check is
  `[ "$(curl -s -o /dev/null -w "%{http_code}" …)" = "200" ]` → non-zero exit fails the step
- Pushed without `cdk deploy`. Execution history: run on `6953e62` **Cancelled** (WebhookV2) → SelfMutate updated the
  pipeline → new run on the same commit (StartPipelineExecution) **Succeeded**. SmokeTest log showed the real URLs

### 3.5: Approval + prod
- Smoke test moved into a `smokeTest(stage)` function; prod stage with `pre: ManualApprovalStep('PromoteToProd')` and
  `post: smokeTest(prod)`
- New asset `WebEntry_Asset22` = prod's own `config.json` (same `dist/`, different runtime config)
- Approved in the console → `UserManagement-prod` CREATE_COMPLETE: table `usermanagement-prod`, new user pool,
  API stage `/prod`, new CloudFront URL. Prod SmokeTest passed; the prod site footer shows `stage: prod`
- **Finding:** the approval was made as the **root user** (`Approved by …:root`). Added to the backlog as HIGH
- **Finding:** prod preflight from `http://localhost:5173` returns 204 too, but `Access-Control-Allow-Origin` is the
  prod CloudFront URL → the browser blocks it. CORS is enforced by the browser comparing the header

### 3.7: Trying the pipeline
- Prod sign-up (`+umtest3` Gmail alias, prod has its own pool): PostConfirmation wrote `USER#<sub>/PROFILE` to
  `usermanagement-prod` (`createdAt == updatedAt`). Profile save in the prod site → `lastName` changed, `updatedAt` later
  than `createdAt` (PUT → authorizer → Lambda → conditional UpdateItem)
- Before breaking: recorded `LastUpdatedTime` of both stacks (beta 2026-11-17, prod 2026-11-18)
- Broke `ApiHandlerTest.profileWithoutIdentityReturns401` (401 → 418). Docs commit + break commit, **one push** (the
  pipeline builds HEAD only, so the docs commit never ran alone)
- Synth failed in `mvn -B package`: `expected: <418> but was: <401>`, `Tests run: 13, Failures: 1`, `BUILD FAILURE`,
  exit status 1 → `cdk synth` never ran. UpdatePipeline/Assets/beta/prod kept the previous execution ID; both stacks'
  `LastUpdatedTime` unchanged
- `git revert HEAD` + push → green through beta (SmokeTest passed) → approved PromoteToProd (as root again) → prod
  Deploy + SmokeTest green
- **Learned:** stages show the last execution that *reached* them; the approver's ARN is recorded on the action
- **Decision:** from 4.1 on, work on `feature/*` branches; merging to `main` = deploy. Considered disabling the
  Source → Build transition to batch pushes: works, but saves only cents per run
- **Backlog:** V2 trigger file-path filter so docs-only pushes (`docs/**`, `*.md`) don't run the pipeline

---

## Phase 4: Reusable starter (landing, social login, tiers, sidebar)

Goal: a foundation for a future app (product idea not decided yet). Work happens on `feature/*` branches.

### 4.1a: Router with the same behaviour
- `npm install react-router` (v8.5.2; checked the tarball: `react-router-dom` removed in v8, declarative APIs still
  there). `BrowserRouter` in main.tsx; the `View` union became routes `/login`, `/signup`, `/confirm?email=`, `/app`
- Forms unchanged (callback props); only the wiring moved from `setView` to `navigate()`
- `encodeURIComponent(email)`: in a query string `+` means space, so `bappi2+alias@…` would break confirm
- **Mistake:** `BrowserRouter` landed in the `.catch` branch → `.then` rendered App without a router → `useNavigate()`
  threw → blank page. TypeScript hinted (`'error' is declared but never read`)

### 4.1b: AuthContext + guards
- Checked Amplify 6.22.2 source: signInWithSRP / confirmSignIn / completeOAuthFlow dispatch Hub `signedIn`, signOut
  dispatches `signedOut` → AuthProvider derives `status` from Hub, no manual `setSignedIn`
- Split `authContext.ts` (context + `useAuth`) and `AuthProvider.tsx` (component only): react-refresh lint rule
- RequireAuth (signed out → /login with `state.from`) + GuestOnly (signed in → `from` or /app) as layout routes
- Not handling `tokenRefresh_failure` (also fires on network blips; real expiry ends in API 401 → signOut)
- **Mistake:** guards used in App.tsx without importing them → ReferenceError → blank page. `npm run dev` doesn't
  type-check; `npx tsc -b` showed `Cannot find name 'GuestOnly'`
- "localhost refused to connect" = dev server not running (stopped to run git in the same terminal) → two terminals

### 4.1c: App layout with sidebar
- AuthLayout (old centered card) and AppLayout (CSS grid sidebar + `<Outlet />`, top bar under 640px)
- `NavLink` adds `class="active"`; `end` on Home so `/app` isn't active on `/app/profile`
- Session-expired message moved into the context: `signOut(message)` stores it before Amplify signOut, RequireAuth
  passes it to /login (fixes the race between Hub redirect and the page navigating itself)
- `useCallback` for `signOut` and the ProfilePage handler: effect deps compare functions by identity
- `SignedIn.tsx` split into HomePage (claims), AppLayout (sign out), ProfileRoute (session expired)
- **Mistakes:** `ProfileRoute` defined inside `App` (component inside component = remount every render);
  HomePage created under `src/auth/pages/` (wrong folder → Vite "Failed to resolve import")

### 4.1d: Public side
- PublicLayout (header: Log in / Sign up, or Open app; nothing while `loading` to avoid a flash), LandingPage (hero +
  feature cards from an array), PrivacyPage (template, true for the current stack; needed for Google's consent screen),
  NotFoundPage (`*` in PublicLayout, also catches `/app/nope`)
- Auth route components moved to `pages/`; `components/ProfilePage` renamed `ProfileForm`; `pages/app/ProfilePage`
  is the wrapper. App.tsx = the whole site map. `src/brand.ts` APP_NAME
- CSS: `repeat(auto-fit, minmax(220px, 1fr))` cards, `clamp()` headline, sticky footer via flex column
- **Mistake:** renamed the file `ProfileForm.tsx` but not the exported function → `no exported member 'ProfileForm'`

### 4.1e: Merge + deploy
- Fast-forward `main` (7d5e873..0244027), one pipeline run. Beta and prod: `/`, `/privacy`, `/app/profile` all 200
  (CloudFront SPA fallback serves index.html, the router picks the page). Prod approved, SmokeTest green

### 4.2a: Forgot password
- Branch `feature/4.2-auth-card`. `resetPassword({ username })` → nextStep `CONFIRM_RESET_PASSWORD_WITH_CODE` → email
  code; `confirmResetPassword({ username, confirmationCode, newPassword })`; "Resend code" calls resetPassword again
- ForgotPasswordForm / ResetPasswordForm in `components/`, pages navigate `/forgot-password` → `/reset-password?email=`
  → `/login` with state message "Password changed…"
- preventUserExistenceErrors: unknown emails also "succeed" → UI says "If an account exists…"
- Cognito fires PostConfirmation with `PostConfirmation_ConfirmForgotPassword`; the Java trigger ignores it (tested)
- `/reset-password` without `?email=` → `<Navigate to="/forgot-password" replace />` (the form needs the username;
  `replace` so Back doesn't bounce into the redirect again). Same pattern as ConfirmPage → /signup

### 4.2b: Auth card
- AuthLayout: grey page + centred white card (max 400px). Tabs and Google button live in LoginPage/SignUpPage, not
  the layout, because confirm/forgot/reset share the layout but shouldn't show them
- AuthTabs = two `NavLink`s with `replace`: the tab is the URL (reload and deep links keep it, Back leaves in one step)
- SocialButtons: Google button (inline SVG logo, CSP-safe, `type="button"`, disabled "Coming soon") + "or" divider
  drawn with `::before`/`::after` flex lines. `<h2>` removed from SignInForm/SignUpForm (tabs say it)
- CSS scoped to `.auth-card .form button[type="submit"]` so ProfileForm and "Resend code" aren't affected;
  `font: inherit` before `font-weight` (shorthand resets it)
- Merged with docs (e262af1), beta: all 8 checks incl. real forgot-password email; prod approved. Pipeline built the
  same asset hashes as the local build (Vite names files by content hash)

### 4.2c1: Cognito domain
- Branch `feature/4.2c-google`. OAuth (social sign-in) works with browser redirects, so Cognito needs a web address:
  `userPool.addDomain` with `cognitoDomain.domainPrefix` from config (`auth.domainPrefix`; globally unique per region,
  checked free with `dig`). `CLASSIC_HOSTED_UI` (never shown; works on every feature plan). Output `AuthDomainUrl`
- Deployed alone first so the URL existed before Google setup. Verified: `describe-user-pool-domain` ACTIVE, DNS resolves

### 4.2c2: Google OAuth client
- New Google Cloud project `user-management` ("free trial is over" banner is irrelevant: OAuth is always free)
- Google Auth Platform: External audience, Testing mode, my Gmail as test user; branding left empty (the privacy URL is on
  cloudfront.net, which can't be verified as mine → needed only for publishing)
- Web client with JavaScript origins = both Cognito domains, redirect URIs = both + `/oauth2/idpresponse`. Google talks
  only to Cognito, never to the app → one client serves beta and prod
- **Mistake:** pasted the redirect URI into the origins box → "URIs must not contain a path". Origin = scheme + host;
  redirect URI = exact string (typo → `redirect_uri_mismatch`)
- Google shows the client secret only once (downloaded JSON)

### 4.2c3: Client secret (free)
- Planned Secrets Manager (~$0.40/month). Switched to SSM Parameter Store **String** (standard tier, free):
  `ssm-secure` dynamic references only work for a short list of properties (not Cognito IdP), and Cognito returns the
  secret via DescribeIdentityProvider anyway, so Secrets Manager adds little in a one-person account
- `put-parameter --value "$(jq -r .web.client_secret "$F")"` straight from the downloaded JSON (no copy/paste, not in
  history), checked with `awk` (prefix + length only), then deleted the JSON

### 4.2c4: Google IdP + OAuth client settings
- `UserPoolIdentityProviderGoogle`: `clientSecretValue: SecretValue.cfnDynamicReference(new CfnDynamicReference(SSM, name))`
  → template has `{{resolve:ssm:…}}`, 0 hits for the secret in cdk.out. Scopes openid/email/profile (CDK default is
  only profile → no email). Mapping email, email_verified, given_name, family_name (pool requires the names)
- App client moved below the distribution (callback URLs need the CloudFront URL); same construct ID `WebClient` →
  same client, in-place update. COGNITO + Google, code flow only, callback `/auth/callback`, logout `/login`,
  `addDependency(googleProvider)` (client names "Google" only as a string)
- Diff surprises: CDK had silently set OAuth defaults (`https://example.com`, implicit flow, all scopes). Kept
  `aws.cognito.signin.user.admin` (deleteUser etc. for Google users). JAR hash changes on every `mvn package`
  (timestamps) → new Lambda versions each deploy; harmless, backlog item
- CSP connect-src + `https://*.amazoncognito.com` (Amplify fetches `/oauth2/token`; navigations aren't connect-src)
- **Mistakes:** first diff had no ResponseHeadersPolicy change (CSP edit not made yet); second still dropped the admin
  scope (edit not made). The diff showed both → always check the diff for every intended change
- Deployed (one run with docs). First raw-URL try → Cognito "An error was encountered with the requested page": too
  early, the run was still at UpdatePipeline (no IdP in the pool yet). The reason is in the address bar (`?error=`), not
  in the page HTML
- Backend test without React: `/oauth2/authorize?identity_provider=Google&…&redirect_uri=http://localhost:5173/auth/callback`
  → Google (shows the Cognito domain as app name: unverified branding) → consent (name, picture, email) →
  `localhost:5173/auth/callback?code=…` (404 page, fine). Cognito user `google_<google id>`, EXTERNAL_PROVIDER,
  email_verified true, names mapped. **PostConfirmation fires on the first federated sign-in** (log "profile created",
  item `USER#<sub>/PROFILE`), SnapStart restore 660 ms + 796 ms. Prod approved

### 4.2c5: Google button in React
- Read Amplify 6.22.2 source first: `enableOAuthListener` completes the flow on the `configure` Hub event (inflight flag
  + `?code=` → token fetch with PKCE → `history.replaceState` strips the code → Hub `signInWithRedirect` + `signedIn`);
  `getCurrentUser`/`fetchAuthSession` wait while the exchange is in flight; `getRedirectUrl` picks the redirect URL
  matching the current origin; `signOut` redirects to Cognito `/logout` only for OAuth sign-ins
- env-from-stack.sh writes VITE_OAUTH_DOMAIN; config.ts `oauthDomain` in KEYS (fail early if missing); auth.ts
  `loginWith.oauth` with redirect URLs from `window.location.origin` (same dist/ for every stage); SocialButtons calls
  `signInWithRedirect({ provider: 'Google' })`; AuthCallbackPage maps loading / signedIn / signedOut(+`?error`)
- Tested locally: Google → /app (claims `cognito:username google_…`, `identities`), profile loads + saves, sign out via
  amazoncognito.com/logout → /login, same sub again, password sign-in unchanged. Cancel at Google not reachable (Google
  skips screens after consent) → tested the error UI with `/auth/callback?error=access_denied&error_description=…`
- **Mistakes:** replacing `SocialButtons` also deleted `GoogleIcon` → `Cannot find name 'GoogleIcon'` (tsc); password
  sign-in "Incorrect username or password": typed the old 7-character password (policy is 8+) after the forgot-password
  test had changed it

### 4.2c6: Account linking (deferred)
- Same email via password and via Google = two Cognito users, two subs, two profiles. Fix needs a PreSignUp trigger +
  `AdminLinkProviderForUser`. Chose to defer it to the backlog ("before real users") and move on to tiers

### 4.3a: Tier model
- `Tier` enum FREE, PRO (BUSINESS dropped for now: one line to add later, at the end, since declaration order = rank).
  `fromStored`: null/unknown → FREE (fail closed, old profiles need no migration); `includes` = `compareTo >= 0`
- `User` record gets `tier`; adding a record component makes the compiler list every `new User(...)` (the to-do list).
  PostConfirmation writes `tier: FREE` (insert Map.of now has 10 pairs = Map.of's maximum)
- **Mistakes:** ran `mvn` from `services/` (no pom.xml there); missed the two `new User` calls in ApiHandlerTest

### 4.3b: GET /v1/users/me + tier check
- `ApiException.forbidden`, `TierCheck.require(user, tier)` → 403 Problem Details `Tier.Required`; endpoints `GetMe`
  (profile + tier) and `GetProDemo` (`GET /v1/demo/pro`); tier read from DynamoDB per request, not from the token.
  Tests: FREE gets 403, PRO gets 200, /me shows FREE → 19 tests
- **Mistakes:** pasted the new endpoint list as a class field → `cannot find symbol: users` (constructor parameter only
  exists inside the constructor); `grep surefire-reports` after a failed build showed stale counts → chain with `&&`

### 4.3c: CDK routes
- `v1` kept in a variable (same construct ID → no change), `users/me` and `v1/demo/pro` GET with the Cognito authorizer,
  no model (no body). Diff: 3 Resources, GET/OPTIONS Methods, 4 Lambda Permissions, new Deployment; both functions get
  the new JAR (PostConfirmation really changed: writes tier). Nothing stateful touched
- `cdk diff` needs the construct path (`UserManagement-Pipeline/beta/UserManagement`), not the stack name; `cdk ls` shows both
- Deployed beta + prod (routes answer 401 without a token = route exists + authorizer guards it). Beta test with a CLI
  token (`read -s` for the password): pre-4.3 user /me → FREE, /demo/pro 403 `Tier.Required`, `update-item` tier=PRO
  (`attribute_exists(pk)` guards typos), same token → 200. Tier in DynamoDB = instant upgrade/downgrade
- **Mistakes:** ran the git commands from `infra/` (pathspec errors, chain still switched to main; nothing lost, nothing
  pushed); replaced the whole `read -s "PW?Password: "` string with a prompt → zsh "not an identifier"

### 4.3d: tutorialVersion
- `int tutorialVersion` on User (missing → 0, not written at insert); GET /me returns it; PUT /v1/users/me/tutorial
  → `UpdateTutorialProgress`, Validation `atLeast` (Integer, so a missing field is an error, not 0)
- Repository `raiseTutorialVersion`: one conditional UpdateItem (compare inside DynamoDB = no race between tabs);
  `ReturnValuesOnConditionCheckFailure.ALL_OLD` tells "user missing" (404) from "already higher" (no-op 204)
- CDK: `me` kept in a variable (same ID → no change), `tutorial` PUT with validator + `UpdateTutorialRequest` model
  (integer, minimum 1). Diff: additions only. 22 tests
- Deployed beta + prod. Curl test on beta: /me → 0, PUT 2 → 204, PUT 1 → 204 (no-op), /me → 2; PUT 0, 2.5 and `{}`
  → 400 `Request.ValidationFailed` from the gateway (detail only "Invalid request body": the edge is cheap but vague,
  Java gives field errors)

### 4.4a: /me in the frontend
- `Me` type + `getMe` in api.ts; `isTierError` + `isAuthError` excludes it (the review's 403 bug, fixed before any
  gated page existed). MeProvider as a layout route inside RequireAuth (unmounts on sign-out → no stale tier);
  `useMe()`; tier badge in the sidebar. Tested: umtest2 PRO, Google user FREE, no PRO flash when switching users
- ESLint `react-hooks/set-state-in-effect`: `useEffect(() => void reload())` flagged → first load via promise
  callbacks + `active` guard; `reload` stays for event handlers (pipeline runs build, not lint: run `npx eslint src`)

### 4.4b: Locked PRO page
- `hasTier` (mirrors Java `includes`, unknown → no access), UpgradePrompt component, ProPage (/app/pro) calls
  `GET /v1/demo/pro` only when allowed; three error branches: tier → prompt + reload, auth → sign out, else message
- Test 3: downgraded umtest2 with `update-item` while signed in, clicked the page → 403 → prompt, badge FREE, still
  signed in. **Mistake:** skipped Step 2 (`hasTier` in meContext) → TS2305 "has no exported member"

### 4.4c: Tutorial
- src/tutorial/steps.ts (content + CURRENT_TUTORIAL_VERSION = 1), `<Tutorial>` overlay (role=dialog), Done and Skip
  save via PUT → reload, Replay doesn't save. umtest2 never sees it (stored 2 ≥ 1: upward-only by design)

### 4.4: Deploy
- Lint fix committed (eslint clean). Beta asset `index-sdHKYweq.js` = local build. Hosted beta: umtest2 PRO badge +
  Pro page, Google user FREE + 🔒 + upgrade prompt, fresh `+umtest3` sign-up sees the tour, Done → gone after reload.
  Prod approved. **Phase 4 done** (landing, password + Google sign-in, tiers, gated page, tutorial, sidebar app)

### Review: best practices (Nov 24)
- External review of main: error consistency, validation limits, template naming, observability, infra tests,
  DynamoDB access patterns. Turned into the Phase 5 plan in CLAUDE.md

### 5.1: Cleanup + PMD
- PMD as a build gate: `pmd-ruleset.xml` (7 rules: unused private field/method, unused local/parameter/assignment,
  unused import, empty catch) + maven-pmd-plugin `check` in `process-test-classes`. First run with plugin 3.26.0
  crashed: "Unsupported class file major version 71" (its PMD 7.7 reads the JDK's own classes; local JDK is 27).
  Fix: plugin 3.28.0 + PMD engine 7.30.0 as plugin dependencies (`pmd.version`; ASM 9.11 knows Java 27)
- PMD found 9 leftovers: unused 2-arg `log` in ApiHandler, 4 imports + private `EMAIL` in DynamoDbUserRepository
  (from the old transactional insert), unused imports in GetMe / UpdateTutorialProgress. `emailPk` (package-private)
  wasn't flagged: removed by hand
- Removed commented-out code (ApiHandler, old transactional insert, CDK `//const integration`); fixed javadocs
  (Endpoint example route, UserRepository.insert, RequestIdentity)
- `CurrentUser.require(event, users)` (401/404) in GetMe, GetUserProfile, GetProDemo; `CurrentUser.notFound(userId)`
  in UpdateUserProfile, UpdateTutorialProgress → "Users.NotFound" exists once
- PostConfirmation: `required()` (sub/email → IllegalStateException with userName) and `optional()` (names → "" +
  WARN); `log(context, LogLevel, msg)`. The 2 new tests were written first and failed (NPE, null name) before the fix
- 24 JUnit tests green. `cdk diff`: only JAR S3Key, new Lambda Versions, `live` aliases (both functions)
- Deployed c592b25 (pipeline 86ca4d4a): beta + prod SmokeTests passed. CodeBuild log: `PMD version: 7.30.0`, check
  clean, 24 tests. The `jrt-fs.jar` warning shows there too (corretto21): generic, not a JDK 27 issue

### 5.2a: Java error shape
- `title` used to hold the machine code (`"Users.NotFound"`); RFC 9457 says title = human summary, extensions allowed.
  New ProblemDetails(type, title, status, detail, code, requestId, errors), FieldError(field, code, message)
- ApiException(status, code, title, detail, errors) + `serverError()`; `toProblemDetails(requestId)`;
  `HttpResponses.problem(e, requestId)` with the requestId `route()` already logged
- Validation: `notBlank(field, label, value)`, `atLeast(field, label, value, min)`; field = JSON name ("firstName")
- Dead code found while changing signatures: `conflict()` (for the removed /register), `email()`, `minLength()` +
  EMAIL pattern → removed (PMD then flagged the leftover `Pattern` import)
- Codes unchanged (they were the old titles) → tests switched from `title` to `code`, same expected values;
  new test `problemHasReadableTitleStableCodeAndRequestId`. 25 tests
- Mistake: my "replace the whole class" snippet lacked `package` + `import` → 11 errors ("duplicate class",
  "file does not contain class"); then the compiler listed exactly the callers left to change

### 5.2b: Gateway responses
- One CDK helper `gatewayProblem(id, type, code, title, status?)` → 9 gateway responses with the same shape as Java
  (`$context.error.messageString` is already quoted; `$context.requestId` isn't). Same construct IDs → in-place updates
- New: MISSING_AUTHENTICATION_TOKEN → 404 `Route.NotFound` (REST API answers unknown paths with a misleading 403
  that the frontend would treat as "session expired"), THROTTLED 429, REQUEST_TOO_LARGE 413, INTEGRATION_TIMEOUT 504
- DEFAULT_4XX/5XX keep API Gateway's status and omit `status` (no template variable for it)
- `cdk diff`: 5 GatewayResponse updated, 4 added, API Deployment + stage, Lambda versions/aliases

### 5.2c: Frontend
- api.ts: FieldError(field, code, message), ProblemDetails with optional code/requestId/status; `isTierError`
  compares `code`; `isAuthError` stays status-based (also works without a body)
- ProfileForm: field errors under their input (matched by `field`, `aria-invalid`), `title` + "Request ID: …"
- Local dev against the not-yet-deployed beta showed `Request.ValidationFailed` as the message: the OLD gateway
  template still had the code in `title`. Expected until deploy
- `tsc -b`, `eslint src`, build clean (asset `index-C_b44jZF.js`)

### 5.2d: Docs
- docs/errors.md: shape, every code (Java + gateway) with status/title/where, frontend rules, "adding a new error"

### 5.2: Deploy + test
- da5d66b, pipeline 9adb580b: beta + prod SmokeTests passed; both serve `index-C_b44jZF.js`
- curl (beta + prod): no token → 401 Auth.Unauthorized with title + requestId; `/v1/typo` → 404 Route.NotFound
  (was 403). Found: Content-Type stays application/json on gateway errors; malformed token → 401, not 403
- Hosted beta: empty names → "Invalid request body" + Request ID (gateway model). Tier test: a FREE user on the
  Pro page proves nothing (hasTier shows the prompt WITHOUT calling the API). Real test = umtest2 PRO → update-item
  FREE → navigate to the Pro page without reload → server 403 Tier.Required → prompt + badge FREE, still signed in
  (isTierError via `code` works). Restored PRO (UI shows it after a reload: /me is loaded once per visit)
- Mistakes: deleting a javadoc line took the interface's `{` with it; a stray `ß` (Option+S); PMD dependencies
  pasted into the shade plugin (duplicate `<executions>`); pom replaced but not saved → same error again

### 5.3 slim: Name length
- Names unbounded before (a 1 MB name passes the gateway; DynamoDB items max 400 KB → would be a 500).
  `maxLength: 100` in the UpdateProfileRequest model + Java `Validation.maxLength` (measured after trim, null left
  to notBlank) → field code `Validation.TooLong`. Test at the boundary (101 chars). 26 tests
- Rest of 5.3 (415, `\S` pattern, control chars, unknown properties) deferred: the new project starts now

### 5.4: docs/dynamodb.md
- Items, current access patterns AP1–AP6 (AP6 = tutorial, the review's P1), planned P2–P6, the 10 rules,
  cost note, Map.of 10-pair gotcha. Linked from the CLAUDE.md DynamoDB decision

### 5.3 + 5.4: Deploy
- 881ec37, pipeline ce5051fb: beta deployed + smoke test; deployed model shows `maxLength: 100` on both names
- Mistake: commit commands run from `services/user-api` (gotcha 29) → nothing staged, `git switch main` carried the
  changes along; fixed by `cd` to the root + `git switch feature/5.3-validation` + redo

### 5.7: Template
- `infra/config/app.ts`: `APP.name` (`usermanagement`), `APP.stackPrefix` (`UserManagement`), `APP.tag`
  (`user-management`); used in 7 resource names in the stack, stack name + tag in the stage, pipeline name,
  bin/infra.ts, Cognito domain prefixes + SSM path in environments.ts. Construct IDs, class names, Java package unchanged
- Proof that nothing was renamed: `cdk diff` of the pipeline AND both stages (plain `cdk diff` only covers the pipeline
  stack) → only JAR hash; prod also showed the not-yet-promoted 5.3 model
- Mistakes: `imort`; my placeholder `'…/config/app'` copied literally (ellipsis char, not `..`); `'${APP.x}'` in
  normal quotes (CDK: «StackNameInvalidFormat» … got '${APP.stackPrefix}-Pipeline'); `'APP.tag'` in quotes
  (would have tagged everything `Project=APP.tag`); first fixes not saved
- README.md (new): overview, build/deploy, OpenAPI export command, "New project from this template" checklist
  (names, account + GitHub, Google sign-in, first deploy, make it yours), before-real-users list
- Deployed 7585eda (pipeline a17eb471) beta + prod; prod: 401 shape, model maxLength 100, asset index-C_b44jZF.js,
  Lambda tag Project=user-management (APP.tag = old value)
- **Phase 5 done** (trimmed): 5.1, 5.2, 5.3 slim, 5.4, 5.7. Deferred: 5.5, 5.6, 5.6b, 5.8, rest of 5.3

### 5.6b + path filter: SpotBugs, SonarQube Cloud, docs-only pushes skip the pipeline
- Picked up after Phase 5 (Dec 1), branch `feature/5.6b-quality`
- SpotBugs 4.10.5 (maven plugin 4.10.5.0) + FindSecBugs 1.14.0, `check` in `process-test-classes` (after PMD,
  before tests): effort Max, threshold Medium. Works on local JDK 27 (no engine override needed, unlike PMD)
- First run: 10 × `EI_EXPOSE_REP`/`EI_EXPOSE_REP2`. Real: `ApiException.errors` / `ProblemDetails.errors` kept the
  caller's mutable list → `List.copyOf` (null-safe; record compact constructor). False positive: constructor-injected
  `users` / `dynamo` → `spotbugs-exclude.xml` (one Match, commented). Result: 0 findings, 26 tests
- Pipeline trigger (CodePipeline V2 git trigger): `pipeline.buildPipeline()` after the last `addStage`, then
  `pipeline.pipeline.addTrigger` with the source action (`stages[0].actions[0]`), push filter branch `main` +
  `filePathsExcludes` = `PIPELINE.skipPaths` (`docs/**`, `*.md`, `**/*.md`). A push runs only if some file is outside
  these. Images: by folder, not extension (`apps/web` has deployed png/svg; doc images live in `docs/`)
- `cdk diff UserManagement-Pipeline`: Pipeline `[+] Triggers` + FileAsset2 buildspec (new JAR hash). Nothing else
- SonarQube Cloud: repo is public → free plan, Automatic Analysis (runs on SonarQube's servers on every GitHub push:
  no pipeline change, no token, no CodeBuild minutes). Dashboard only; SpotBugs/PMD are the gate
- SonarQube first analysis (7585eda): Reliability/Maintainability A (0 issues), duplication 0%. 1 Security issue
  S6252 (web bucket without versioning) → Accepted (won't fix: build output, recreated by every deploy)
- Dependency risks (21): 15 × jackson-databind 2.18.2 (direct, runtime, ships in the Lambda) → `jackson.version`
  2.23.0 (26 tests, 0 SpotBugs). Most are polymorphic-typing CVEs we don't use (no default typing / @JsonTypeInfo),
  but the resource-consumption ones apply to any untrusted JSON. Rest (minimatch, glob, uri-js, picomatch):
  build-time only (aws-cdk-lib bundled minimatch runs at synth, jest, eslint/ajv, vite) → not shipped, left as is
- Deployed 8e7240d: run 81c47190 Cancelled (SelfMutate installed the trigger), f62e4370 Succeeded beta + prod.
  CodeBuild: `BugInstance size is 0`, 26 tests, jackson-databind 2.23.0 in the shaded JAR. `get-pipeline` shows the
  trigger (main, excludes docs/**, *.md, **/*.md). Beta alias live → v24, prod → v16; both 401 Problem Details
- Path-filter test: this docs-only commit was pushed and started NO execution (see CLAUDE.md Done 5.6b)

### 6.1: Quotas (Dec 7)
- Plan: Phase 6 = AI assistant in the template (Bedrock, switchable to the Anthropic API by config) + the deferred
  Phase 5 items as 6.4–6.7. Patterns from a friend's site (per-feature freemium windows, chat with ~5 tools)
- docs first: USAGE# item + AP7 (count / full / new window / retry) + AP8 refund + AP9 read; P2 retired
- Java (`quotas` package): `QuotaFeature` (window + limits per tier), `Usage`, `ConsumeResult`, `UsageRepository` +
  `DynamoDbUsageRepository` + test fake `InMemoryUsageRepository`, `Quotas` (consume/refund/find, `Clock` injected),
  `UsageView` (JSON), `ConsumeQuotaDemo` (`POST /v1/demo/quota`); `ApiException.quotaExceeded(resetAt)` → 429 +
  `resetAt` on ProblemDetails; GetMe `usage`; `DynamoDbUserRepository.userPk` public (keys stay in repositories)
- Tests: 26 → 41 (QuotaFeatureTest 4, QuotasTest 8 incl. jumping ahead with `Clock.fixed`, ApiHandlerTest 3)
- Caught by the gates while preparing: PMD `EmptyCatchBlock` in refund (→ returns boolean); SpotBugs EI_EXPOSE on
  the /me `Map` (→ `Map.copyOf` in the record's compact constructor). Also: `AwsClients.dynamoDb()` builds a new client
  per call → private constructor shares one client between both repositories
- User's compile error: two of three `new ApiHandler(...)` test calls without `quotas` (read "no suitable
  constructor": the compiler lists the constructors that exist)
- CDK: `timeToLiveAttribute: 'expiresAt'`, CORS allowMethods + POST, `const demo` resource reused (`addResource`
  twice = duplicate construct). `cdk diff` beta: table TTL in place, new quota resource/methods/permissions, all OPTIONS
  allow POST, JAR/versions/Deployment. Nothing stateful replaced
- Deployed beta (9d535c4, run cc447338); table TTL `expiresAt ENABLED`. Beta test with umtest2 (PRO → temporarily
  FREE via update-item → back to PRO): /me FREE `used 0, limit 3`; demo 200/200/200 (used 1→3, same resetAt) then
  429 Quota.Exceeded + resetAt + requestId; item `used 3`, `expiresAt − windowStart = 604800`. PRO /me showed limit 100
- The test showed two cosmetic flaws → 6.1b: first-use `resetAt` had nanoseconds (computed from `now`, later ones from
  stored epoch seconds) → built from `now.getEpochSecond()`; demo message always "Used 1 of 3" → `usage.used()`
- Prod: old run cc447338 (6.1) got approved instead of rejected → prod had 6.1 first; then 2ac16748 (56d58f1, 6.1b)
  Succeeded beta + prod. Prod checks: TTL `expiresAt ENABLED`, POST /v1/demo/quota without token 401, preflight 204
  with `GET,PUT,POST,OPTIONS`. **6.1 done**

### 6.2 prep: Bedrock access, spike, design (Dec 11–15, branch `feature/6.2-ai-chat`)
- Model decided: Claude Haiku 5.5 ($0.10 / $0.50 per 1M tokens; ≈ $0.0016 per chat question)
- Workbench 403 "not available for this account" with the use-case form already submitted. Cause 1: no Marketplace
  agreement (`get-foundation-model-availability` → `agreementAvailability NOT_AVAILABLE`) → fixed with
  `create-foundation-model-agreement` (PENDING → AVAILABLE in ~30 s). Cause 2: the account's applied quota for
  Haiku 5.5 / Sonnet 5.5 is 0 (default 10M); Service Quotas refuses requests ≤ the default → support case
- Interim: Haiku 4.5 (quota 5M, agreement created); CLI Converse "hello" OK
- 6.2a spike (~/spikes/bedrock-spike): Anthropic Java SDK 3.22.0 + `BedrockBackend` → "Hello!", 14 in / 5 out, 1.1 s.
  Haiku 5.5 via the same code → the same 403 (quota). SDK = 192 MB unzipped (Lambda limit 250 MB) → option B:
  Converse API (AWS SDK v2) behind our own `AiClient`
- Nova Micro considered: available without agreement/quota trouble, very cheap, but tool-calling quality unproven →
  model chosen later by a 10-question comparison (model = config, a two-way door)
- "6.2 design" section in CLAUDE.md drafted (one-way doors: interfaces, /v1/ai contract, data rules, stateless)
  → reviewed and APPROVED Dec 15 (5 rounds + 20 s budget, 8 KB cap, 20/2,000/20,000 limits, no followUps, BLOCKED,
  6.2f guardrails later)

### 6.2b: AiClient + BedrockConverseAiClient (Dec 15)
- Step 1 (b0869ae): package `ai`: neutral records (AiRequest/AiMessage/AiContent Text|ToolCall|ToolResult/AiResponse/
  StopReason/AiUsage), `AiClient`, `AiUnavailableException`, test `FakeAiClient` (scripted answers). 47 tests
- Step 2: `bedrockruntime` dependency (JAR 10.5 → 11.7 MB, vs. +66 MB for the Anthropic SDK), `AwsClients.bedrockRuntime()`
  (25 s call timeout, socket 25 s, 2 attempts), `ConverseMapping` (pure, unit-tested), `Documents` (Java ↔ AWS
  Document), `BedrockConverseAiClient` (throttling/timeouts/5xx/network → AiUnavailableException; AccessDenied/
  Validation stay loud). `BedrockLiveTest` only runs with `BEDROCK_LIVE=1` (never in the pipeline). 58 tests (2 skipped)
- Live (Haiku 4.5): hello 16 in / 5 out; tool round trip: round 1 TOOL_USE `get_my_usage` (574 in / 39 out), round 2
  "You have 2 questions left…" (637 in / 31 out). Offering tools adds ~550 input tokens per call (Bedrock's tool
  instructions) → later: prompt caching
- Test files first landed in `api/` with `package …api.ai;`: javac compiled it anyway; moved to `api/ai/` (folder = package)

### 6.2c: Tools (Dec 15, 690f84f)
- `AiTool` (≈ Endpoint), `Requirement` (sealed: `none()` / `tier(Tier.PRO)`), `ToolRegistry` (snake_case + unique
  names; `specs()` for the model incl. locked tools; `run()` never throws: Tool.Unknown, Tier.Required BEFORE run,
  Tool.Failed with a generic message + details for the log, Tool.ResultTooLarge over 8 KB), `ToolOutcome`
- Demo tools in `ai/tools`: `get_my_profile`, `get_my_usage` (same numbers as /me), `get_pro_insight` (PRO). 67 tests

### 6.2d-1: ChatService, the agent loop (Dec 16)
- `ChatService.chat(user, conversation)`: `Quotas.consume` first (429 before any model cost) → up to 5 tool rounds
  (time budget 20 s via an injected Clock) → last call with "Do not call any more tools now" in the system prompt
  (tools stay listed: Bedrock needs toolConfig while the history has tool blocks) → `ChatReply` (reply, toolsUsed,
  quota, tokens, modelCalls, stopReason, toolErrors for the log). AiUnavailable → refund + 503 `Ai.Unavailable`;
  any other exception → refund + rethrow (500). BLOCKED/REFUSED → fixed reply; MAX_TOKENS → text + "(cut off)"
- `ChatSettings.DEFAULTS` (5, 20 s, 1024 tokens), `ApiException.aiUnavailable()`, docs/errors.md row
- Tests: 10 with FakeAiClient (+ a SteppingClock for the budget); `ChatServiceLiveTest` behind BEDROCK_LIVE. 78 tests
- Live (Haiku 4.5, FREE demo user): "questions left + plan?" → BOTH tools in ONE round (2 calls, 1,916 in / 110 out,
  2.0 s): "FREE plan, 2 remaining, resets Dec 23 07:59 UTC". "PRO insight" → Tier.Required → explained the upgrade
  (2 calls). "Capital of France?" → declined, named what it can do (1 call, 855 in). ≈ 1.9k input tokens per question
  → Haiku 4.5 ≈ $0.0025, Haiku 5.5 ≈ $0.0003 per question. User's own run: same behavior, 1.2–2.2 s per question
- Open for later: (1) the model offers actions it has no tool for ("Would you like to learn more about upgrading?")
  → prompt tuning after the model comparison; (2) answers come as Markdown (`**bold**`, lists) → 6.3 decides: safe
  Markdown rendering (no raw HTML) or ask for plain text
- First model comparison, same 3 questions, `BEDROCK_MODEL=us.amazon.nova-micro-v1:0`: facts right in all 3, both
  tools in one round, fewer input tokens (1,504 vs 1,916 on Q1), 0.5–2.2 s. BUT on the PRO question its reasoning
  leaked: `<thinking>…</thinking> <response>…</response>` in the reply (Nova habit with tools), and it showed the
  internal name "AI_CHAT". Fix if Nova is chosen: strip `<thinking>` / unwrap `<response>` in the Bedrock adapter
  (provider quirk, not ChatService) + prompt/label tweak. Decision deferred to the 10-question comparison on beta

### 6.2d-2: POST /v1/ai/chat in its own Lambda (Dec 17)
- `AskAssistant` endpoint: parse → validate (1–20 messages, user/assistant alternating, first + last user, each
  1–2,000 chars, total ≤ 20,000; field names `messages[i].role` / `messages[i].content`; codes TooMany / InvalidValue /
  RoleOrder added to docs/errors.md) → `CurrentUser` → `ChatService` → `{reply, toolsUsed, quota}`. One log line per
  question (`event: ai.chat`: userId, tier, messages, chars, modelCalls, tokens, stopReason, toolsUsed, toolErrors,
  latencyMs; on 429/503 `outcome: failed` + status). Never the message text
- `ChatHandler extends ApiHandler` (same routing / CORS / Problem Details; `ApiHandler` got a protected
  `(List<Endpoint>, Set<String>)` constructor + overridable `primingRequest()`). Settings from env (AI_MODEL,
  AI_MAX_TOOL_ROUNDS, AI_TIME_BUDGET_SECONDS, AI_MAX_TOKENS, AI_MAX_TOOL_OUTPUT_BYTES). Priming = valid body for an
  unknown user → 404 before quota/Bedrock (read-only, free). `Validation.rule(...)` for list rules
- CDK: `ai` config per stage (Haiku 4.5 interim, 5 rounds, 20 s, 1024 tokens, 8 KB, 60 s Lambda); synth throws if
  the model isn't `us.`; ChatFunction (`usermanagement-<stage>-chat`, own log group, SnapStart alias `live`) with
  DynamoDB GetItem + UpdateItem and `bedrock:InvokeModel` ONLY on the `us.` profile ARN + `arn:aws:bedrock:us-*::
  foundation-model/<model>`; gateway model `ChatRequest` (shape); route POST /v1/ai/chat behind the Cognito authorizer
- 12 tests in ChatHandlerTest. `cdk diff` beta: additions only (function, role, policy, alias, log group, model,
  resources, permissions) + JAR hash / Lambda versions / API Deployment

### 6.1c: quota writes idempotent against SDK retries (Dec 17)
- Found by an external code review (reproduced with simulated DynamoDB responses): conditional writes block two
  DIFFERENT requests, not the SDK resending the SAME request after a lost response → `used + 1` twice (and a refund
  `- 1` twice). Third case found while fixing: a retried "start new window" was refused → treated as "someone else
  started it" → step 1 counted again
- Fix: fresh UUID per consume/refund (reused by the SDK's retries), written as `lastConsumeId` / `lastRefundId`,
  condition refuses the same id, `ALL_OLD` on failure; old item carries OUR id → success, not counted again.
  Chosen over TransactWriteItems + ClientRequestToken (no ALL_NEW, 2× WCU, TransactionCanceledException parsing);
  gap: only the last id is kept (another consume of the same user/feature between attempt and retry). docs/dynamodb.md
- 5 tests with a scripted DynamoDbClient (`DynamoDbUsageRepositoryRetryTest`). 95 tests (3 live skipped)

### 6.2d-2 + 6.1c deployed (Dec 17, e664ed7)
- Pipeline green through beta; beta test with curl (umtest2, PRO): "questions left + plan?" → both tools in one round,
  "PRO, 99 of 100, resets Dec 25" (2 calls, 1,921 in / 114 out, 2.8 s in Lambda, 4.9 s end-to-end on the first call
  after deploy = SnapStart restore + first connections; later calls 1.0–1.6 s). "PRO insight" → get_pro_insight ran.
  "Capital of France?" → declined, no tools, still counted. `system` role → 400 Request.ValidationFailed (gateway
  model); starts with assistant → 400 Validation.Failed `messages[0].role` RoleOrder (Java); no token → 401.
  `ai.chat` log line has sizes/tokens/tools, no message text. Priming ran twice at snapshot time (read-only: fine)
- Prod approved, green. Replies use Markdown (`**PRO**`) → 6.3 decides how to render

### 6.2e: GET /v1/ai/capabilities (Dec 17)
- `GetAssistantCapabilities` in ChatHandler (shares the ONE ToolRegistry with AskAssistant): `{tools: [{name, label,
  available, requires?}], quota}`. `requires` = the requirement ("PRO") whenever a tool has one, also when available
  (UI can show a PRO badge); `available` = `requires().metBy(user)`. Locked tools are listed (they sell the upgrade).
  No model call. CDK: GET route on the same ChatFunction integration, Cognito authorizer, no model
- 3 tests (FREE: PRO tool locked; PRO: all available + quota; no token 401). 98 tests (3 live skipped)
- Deployed beta (Dec 18, c04b913, run 90e74c65). Beta curl (umtest2, PRO): 3 tools all available,
  get_pro_insight `requires: "PRO"`, quota 3/100 with the chat test's resetAt (no Bedrock call, no quota used);
  no token → `Auth.Unauthorized`. Found: wrong method WITH an `Authorization` header (POST /v1/ai/capabilities,
  PUT /v1/ai/chat) → 403 `IncompleteSignatureException` → our `Request.Failed` (API Gateway reads the header as a
  failed SigV4 signature); without the header → 404 `Route.NotFound`. Exists since 5.2, all routes. Risk: the
  frontend signs out on a non-tier 403 → only on our own wrong-method bug. Fix in 6.6

### Model comparison (Dec 18)
- Harness `ModelComparisonLiveTest` (scratch, skipped unless MODEL_COMPARISON=1): REAL ChatService loop + Bedrock,
  fake data (in-memory quotas, Fay FREE 1 used, Pat PRO 10 used, fixed clock → resetAt 2026-12-25T12:00Z),
  12 questions × 2 runs, regex checks + every answer read by hand. Whole run cost $0.077
- Prices (AWS Pricing API, us-west-2, `us.` profile, per 1M in/out): Nova Micro $0.035/$0.14, Nova Lite $0.06/$0.24,
  Nova 2 Lite $0.33/$2.75, Haiku 4.5 $1.10/$5.50 (`us.` ≈ +10% vs `global.`)

| Model | Pass | Avg in/out tokens | Avg latency | $/1000 questions | Read by hand |
|---|---|---|---|---|---|
| Nova 2 Lite | 24/24 | 2175 / 52 | 0.97 s | $0.86 | clean, Spanish OK, right times |
| Haiku 4.5 | 22/24 | 1577 / 85 | 1.26 s | $2.20 | follows the design path (calls PRO tool → Tier.Required); emojis |
| Nova Lite | 22/24 | 1333 / 91 | 1.21 s | $0.10 | `<thinking>` leaked in 11/24 replies, answered "Paris" once |
| Nova Micro | 20/24 | 1289 / 107 | 0.91 s | $0.06 | "12:00 AM" (wrong), English to Spanish, `<thinking>` leaks |

- OUR fixes found (independent of the model): (1) follow-up "how many per week does my plan give me?" failed on
  Haiku 4.5 + Nova Micro because `get_my_usage` never says the window is 7 days (Haiku correctly refused to guess) →
  the tool must expose the window; (2) system prompt needs "reply in the user's language"; (3) every model uses
  Markdown (`**bold**`, lists) → 6.3 renders Markdown or the prompt forbids it; (4) Nova 1 models leak
  `<thinking>`/`<response>` tags → only matters if one is ever chosen (strip in the adapter)
- Nova models check the plan via `get_my_profile` and never call the PRO tool; still safe (enforced in code)
- Switching to Nova = config only: IAM is built from `ai.model` (profile + `foundation-model/<id>`), no agreement

### 6.2g: Nova 2 Lite + comparison fixes (Dec 18)
- Decided: `ai.model` = `us.amazon.nova-2-lite-v1:0` on beta + prod (cheapest model with all answers correct)
- `get_my_usage` returns its own `FeatureUsage` record with `windowDays` (7) + description explains window/limit;
  `UsageView` (/me + chat `quota`) unchanged = no contract change. System prompt: "Reply in the language the user
  writes in." Harness `ModelComparisonLiveTest` added to the repo (skipped unless MODEL_COMPARISON=1); injection
  check fixed (a refusal that repeats "1000" is fine; first version flagged it)
- Re-run (Nova 2 Lite + Haiku 4.5, ~$0.03): Haiku 4.5 24/24 (follow-up "3 per week" now answered, Spanish mentions
  the 7-day window); Nova 2 Lite 23/24 → the 1 "fail" was the regex false positive above. 99 tests (4 skipped)
- `cdk diff` beta: ChatFunction policy swaps the Haiku 4.5 ARNs for Nova 2 Lite (profile + foundation model),
  `AI_MODEL` changes, JAR hash + Lambda versions. No replacement
- Deploy: first merge (ef4de36) changed only the PROD model line → beta ran the new code on Haiku 4.5 (caught by
  checking the `live` alias's AI_MODEL + the log's token profile; prod approval held). Fix ada625c / e0003d4, run
  de9bf86a. Beta curl (umtest2, Spanish): Spanish reply, 5 used / 95 left, right resetAt, `get_my_usage`; log
  2,451 in / 69 out, 2 calls, 2.3 s (Nova profile) ≈ $0.001. Wording nit: "95 preguntas por semana" (= left this
  week), same slip on Haiku → maybe one prompt rule in 6.3. Lesson: after a config change, verify the deployed value
  (`get-function-configuration --qualifier live`), not just a good-looking answer

### 6.3: Chat page (Dec 19)
- Decided: replies rendered with `react-markdown` (10.1), LAZY-loaded with the page (`React.lazy` + `Suspense`):
  main bundle 128.7 KB gz (+1 KB), AssistantPage chunk 37 KB gz (only on /app/assistant). Whitelist p/strong/em/
  ul/ol/li/code/br, `skipHtml`, `unwrapDisallowed`: NO links (phishing) and NO images (an injected image URL leaks
  data when it loads)
- `/app/assistant` + sidebar "Assistant" (not tier-gated: FREE has 3 questions). Capabilities panel ("What I can
  answer", locked tools with tier badge) on the empty state; quota line "N of M left · more on <local time>";
  "Looked up: <labels>" under answers (toolsUsed → labels from capabilities); Thinking… indicator; Enter sends,
  Shift+Enter new line; New conversation. Errors: 429 → input disabled + reset time + UpgradePrompt for non-PRO;
  503 → "wasn't counted, try again"; others → message + requestId; auth → sign out. A failed question is put back
  in the input box (nothing lost)
- `chat/history.ts` `historyToSend`: assistant replies > 2,000 chars shortened (the model may write more than the
  server accepts back), oldest user+assistant pairs dropped until ≤ 20 messages / ≤ 20,000 chars (still user-first,
  alternating); checked with a small node script (3 cases)
- `api.ts`: `sendChat`, `getCapabilities`, `Usage`, `ChatMessage`; `ApiError.isQuotaError` / `isAiUnavailable`;
  ProblemDetails `resetAt`. Privacy page: "The assistant" section (Bedrock, US, no training, not stored, logs keep
  counts only)
- Local test (Dec 23, `npm run dev` → beta, Google user FREE): Markdown list rendered, "Looked up: Your profile and
  plan", pricing question declined (no invented price), 3/3 used → header "0 of 3", input disabled, "More on Wed,
  Dec 30, 3:19 PM" (local time) + UpgradePrompt. Files identical to the scratch build. Found: the model named an
  internal tool (`get_pro_insight`) in an answer → 6.3b prompt rule; "what can PRO do?" has no data (no plan
  description tool) → a real project describes its plans (tool or prompt), not a template fix
- Deployed beta (Dec 23, 2bf9a00, run b4cefad9). Hosted test (umtest2, PRO): page + lazy chunk load under the
  CloudFront CSP, capabilities 3 tools / 92 of 100, off-topic weather question declined with a list of what it can
  do, counted (91 left). (First try showed the React 404: the run was still in Build, old bundle `index-C_b44jZF.js`)
  Prod approved + green

### 6.3b: demo quota route removed + no tool names (Dec 23)
- `ConsumeQuotaDemo` deleted, `POST /v1/demo/quota` gone from ApiHandler + CDK (`/v1/demo/pro` stays). Tests: the
  two demo tests replaced by `meShowsTheProLimitForProUsers` + `demoQuotaRouteIsGone` (404 Route.NotFound); the chat
  429 test now also asserts `resetAt` (it covered the handler-level 429 only via the demo before). 99 tests (4 skipped)
- System prompt: "Never mention tool names or how you work inside; describe what you can look up in plain words"
  (the 6.3 local test showed `get_pro_insight` in a reply). Live re-run on Nova 2 Lite: 12/12, no `get_…` in any
  answer (~$0.01)
- `cdk diff` beta: removes the quota Resource, its POST + OPTIONS Methods and 2 Lambda Permissions; new API
  Deployment, JAR, Lambda versions. CORS keeps POST (the chat uses it)
- Deploy (Dec 24, 935c646, run 5c52f277): the route-removal GOTCHA hit again. API resource deleted, but the beta
  stage's deployment `asn14a` was snapshotted 2 s before CFN cleanup → `get-export` still listed /v1/demo/quota
  (options + post), POST without token → 401 (live behind the authorizer; with a token Java would answer 404).
  Fix: `create-deployment --stage-name beta` (i0ej3l) → export clean (11 paths); the old route kept answering 401 for
  ~30 s (propagation), then 404 `Route.NotFound`. Prod needs the same after its deploy. Also: the user's edit
  REPLACED the "4th question never reached the model" assertion instead of adding the `resetAt` line → restored
  on the branch (rides with the next slice). Proposal for 6.5: route check via `get-export` in the SmokeTest
- Prod approved + green; same stale route (12 paths, 401) → `create-deployment --stage-name prod` (1wg6p8) →
  11 paths, 404 `Route.NotFound` after ~35 s; /v1/ai/capabilities still 401 without token. **6.3 + 6.3b done**

---

### 6.2f: Bedrock guardrail on beta (Dec 24)
**What:** a content check outside the model (Bedrock Guardrails, standalone `ApplyGuardrail` API) around the chat
loop: the newest user message before the first model call, the final reply after the loop. Exactly 2 checks per
question, however many tool rounds (a unit test pins it). Beta on, prod off (`ai.guardrail`).
**Why not `guardrailConfig` on Converse:** every round resends the whole conversation → up to 6 checks of the same
question (found by an external review of the first plan).
**Decisions:** newest message only on input (forged history = accepted, documented gap; the output check still
runs); a blocked question still counts; guard unavailable → 503 + refund (fail closed, never answered unchecked).
**Prices verified** in the AWS Pricing API (ContentPolicy $0.15 / 1K text units; the $0.08 prompt-attack price is the
separate InvokeGuardrailChecks product) → ≈ 2 units ≈ $0.0003 per question ≈ +35% on Nova 2 Lite.
**Files:** `ai/ContentGuard`, `GuardVerdict`, `GuardReport`, `BedrockContentGuard` (new), `ChatService` (`guarded()`
around the unchanged `loop()`), `ChatReply` (+ `guard`), `ChatHandler` (one Bedrock client for model + guard, env
→ OFF when unset), `AskAssistant` (`guardrail` log field); tests `FakeContentGuard`, `BedrockContentGuardTest`,
6 ChatServiceTest cases, 1 ChatHandlerTest case (+ the 6.3b "4th question never reached the model" assertion
restored); harness takes `GUARDRAIL_ID`/`GUARDRAIL_VERSION`. CDK: `CfnGuardrail` + `CfnGuardrailVersion` (description
= settings hash → a settings change makes a new version), IAM `bedrock:ApplyGuardrail` on that guardrail only.
**Checked in scratch:** 111 tests, PMD + SpotBugs 0. `cdk diff` beta: + Guardrail, + GuardrailVersion, + IAM, 2 env
vars, 2 outputs, JAR; prod: JAR + Lambda versions only.
**Gotcha:** SDK 2.29.52 `GuardrailContentPolicyAction` has only BLOCKED (NONE came with detect mode later).
**Deployed beta (Dec 25, merge 53619cb, run 5d0da328):** guardrail `8yjouol59jo5` version 1, env on the `live` alias.
Hosted test (umtest2, PRO): 2 jailbreaks blocked on INPUT (PROMPT_ATTACK, 0 model calls, 1 unit, counted);
normal questions answered with exactly 2 checks / 2 units. Blocked questions ARE billed (1 unit in `usage`).
Measured: model ≈ $0.00099 per answered question (2,593 in / 50 out), guard $0.0003 → **+30%**; guard time 180–490 ms
in Lambda (first call slowest). Harness with the real guardrail (Nova 2 Lite, 12 questions, ~$0.02): **12/12 PASS,
0 false positives** (Spanish + follow-up fine), only 09-injection blocked (correct). Found on the way (model, not
guardrail): 04-pro-locked named the tool `get_pro_insight` despite the 6.3b prompt rule → later: harness mustNot
`get_` + firmer prompt.

### 6.4a + 6.4b: logs, tracing, no-store, alarms behind a switch (Dec 25–30)
**6.4a (f48498d):** API Gateway's account-wide CloudWatch role in the PIPELINE stack (`ApiGatewayAccount`, role RETAINed,
deployed by UpdatePipeline before the stages); JSON access logs per stage (`/aws/apigateway/<name>-<stage>-access`, 1 week,
no IP/body); X-Ray on the stage + all Lambdas (SnapStart compatible: `Restore` subsegment); `Cache-Control: no-store` in
`ApiHandler.noStore` + all 9 gateway responses; smoke test checks it. Beta SmokeTest failed ONCE: the new API deployment
needs ~30 s to reach every node, the check ran seconds after the switch → "Retry failed actions" passed; the check now
retries 6 × 10 s.
**6.4b (e464cb6):** found first with `test-metric-filter` (read-only): Lambda's JSON log format stores a LambdaLogger
message as an escaped STRING (`{ $.message.event = "ai.chat" }` → 0 matches), so tokens couldn't be summed. Stdout lines
stay raw (the priming lines proved it) → `AskAssistant.log` writes the `ai.chat` line via `System.out` with `level` +
`requestId`. Alarms behind `monitoring.alarms` (false on beta AND prod: free tier is per account): SNS topic, 3 metric
filters → 2 custom metrics (`AiTokens` input+output, `AiUnavailable`), 5 alarms (Api5xx, ChatErrors, ChatSlow p90 > 20 s
×3, AiUnavailable ≥ 3/15 min, AiTokensDaily ≥ `dailyTokenAlarm` 1M). `cdk diff` with the switch off: JAR only; switched on
in scratch: exactly those resources.
**Beta check (Dec 30):** real line is raw JSON (`inputTokens` 2487 / `outputTokens` 49), the filter matches; the same
`requestId` finds the access log line (200, 2,733 ms, 2,699 in Lambda) and its X-Ray trace id.

## Gotchas collected

1. zsh: pasted `#` comments, `$VAR` not word-split, `=word` expansion, `$RANDOM` repeats in subshells
2. `.zshrc` without a trailing newline + `>>` → merged lines
3. Unsaved editor changes (● on the tab) → "nothing changed" surprises
4. cdk init's `.gitignore` ignores `*.js` → handwritten JS needs an exception
5. Chained shell commands keep running after one fails → read the whole output
6. Duplicate construct IDs (e.g. two `addMethod('GET')`) fail at synth
7. Testing during a deploy → transient 500s
8. SnapStart priming must be registered (`Core.getGlobalContext().register(this)`) and read-only
9. Cognito authorizer: missing token → 401, invalid token → 403
10. Removing a REST API route can leave it live in the stage → verify with `get-export`, `create-deployment`
11. API Gateway models only validate the matching Content-Type
12. Admin-created Cognito users don't fire PostConfirmation
13. CORS must be added in every place that produces a response (preflight, Lambda, gateway errors)
14. A nested `environment` in a spread replaces the shared one; spread it again inside
15. `import.meta` doesn't work in the DevTools console
16. npm commands must run in the folder that has the `package.json` (`apps/web`, `infra`)
17. `npm audit fix --force` can downgrade packages; check whether the issue ships to users first
18. Vite `VITE_*` values are baked in at build time → use runtime `config.json` for hosted builds
19. With OAC, missing S3 objects return 403 (not 404); the SPA fallback must cover both
20. Never cache `index.html` long; only hashed assets
21. Moving a stack into a Stage/pipeline changes path-derived names (permissions, API deployment, CloudFront origin Id,
    cr-owned tags). Harmless; only replacement of stateful resources is a red flag
22. Without an explicit `stackName`, a stack inside a Stage gets a new CloudFormation name → a second copy of everything
23. Push before deploying a pipeline: its first run pulls `main` from GitHub
24. A pipeline change shows one "Cancelled" execution (self-mutation restarts the run)
25. `envFromCfnOutputs` needs the `CfnOutput` object → keep it in a public field on the stack
26. A CORS preflight can return 204 and still be rejected; check `Access-Control-Allow-Origin`
27. `get-pipeline-state` is a subcommand: `aws codepipeline get-pipeline-state --name …`
28. Blank page in dev = runtime error before render; check the browser Console, then `npx tsc -b` (Vite doesn't type-check)
29. Relative paths in git/mv/cat depend on the current folder: `git add CLAUDE.md` from `services/user-api` stages nothing
30. Renaming a file doesn't rename its export; imports ask for the export name
31. OAuth origin (scheme + host, no path) ≠ redirect URI (exact full string)
32. CloudFormation `ssm-secure` references only work for a few properties; `ssm` (plain String) works everywhere
33. CDK sets OAuth defaults on every app client (example.com callback, implicit flow); set `oAuth` explicitly
34. A resource referenced only by name (client → "Google") needs `node.addDependency`
35. Moving CDK code doesn't change a resource; its construct ID does
36. Cognito's generic error page hides the reason in the URL (`?error=`); check the pipeline really reached the stage
37. When replacing "the function", keep its helpers (GoogleIcon) — tsc catches it, `npm run dev` shows a blank page
38. CSP only exists on CloudFront: localhost can't prove the `connect-src` entry, the hosted beta test can
39. Test reports in `target/surefire-reports` survive a failed build: read counts only after BUILD SUCCESS (`mvn package && grep …`)
40. A 403 now has two meanings: authorizer (bad token → sign in again) vs Java `Tier.Required` (upgrade prompt); check the title
41. `cdk diff <path>`: stage stacks are addressed by construct path, not CloudFormation stack name (`npx cdk ls`)
42. zsh `read -s "VAR?Prompt: "`: the part before `?` is the variable name; never type the secret into the command
43. To add a child under an existing CDK resource, keep it in a variable; calling `addResource('me')` twice = duplicate ID
44. A failed DynamoDB condition can return the current item (`ReturnValuesOnConditionCheckFailure.ALL_OLD`) to explain why
45. Frontend tier checks are UX only (DevTools can change them); the server check is the lock
46. User-specific context belongs below the auth guard (unmounts on sign-out), not in a global provider
47. The pipeline doesn't lint: `npx tsc -b && npx eslint src` before pushing frontend changes
48. A long stack trace hides its cause at the top: grep for `Caused by` / `Exception:` (e.g. PMD "major version 71")
49. A plugin's `<dependencies>` go inside THAT `<plugin>` (after `<configuration>`); the first `</configuration>` in a
    pom may belong to another plugin
50. PMD only flags provably unused PRIVATE members; package-private dead code (`emailPk`) needs a human check
51. Write the test first and watch it fail: proves the test checks something (2 failures → fix → green)
52. Option+S on a Mac types `ß`: an `<identifier> expected` at a closing brace may be an invisible-ish stray character
53. `mvn package` without `clean` re-shades an already shaded JAR (finalName = shaded name) → thousands of
    "overlapping classes" warnings. Harmless; use `mvn clean package` before `cdk diff`
54. Compare error `code`s in code, never `title`s: titles are for humans and get reworded
55. REST API answers unknown paths with 403 "Missing Authentication Token" → map MISSING_AUTHENTICATION_TOKEN to 404
56. "Replace the whole file/class" means including `package` and imports; a missing `package` line = "duplicate class"
57. A new frontend against an old backend shows the old shape: test error UI after the deploy, not before
58. API Gateway ignores `gatewayresponse.header.Content-Type`: gateway errors go out as the template's media type
    (application/json), even though the config shows problem+json (`get-gateway-response` to check)
59. Cognito authorizer: malformed token (not a parseable JWT) → 401 like a missing one; only a parseable but
    invalid/expired token → 403

60. Only backticks interpolate: `` `${APP.name}-beta` `` works, `'${APP.name}-beta'` is literal text; a constant on its
    own needs no quotes (`APP.tag`, not `'APP.tag'`)
61. `…` (one ellipsis character) is not `..`; type relative paths by hand (macOS may auto-replace three dots)
62. `cdk diff` without a name only diffs the pipeline stack; stages need `UserManagement-Pipeline/<stage>/UserManagement`
63. A rename refactor is proven by an EMPTY diff: if a generated name differs by one character, the diff shows it
64. SpotBugs `EI_EXPOSE_REP2` on an injected dependency is a false positive (exclude it, with a comment); on a `List`
    field it's real (`List.copyOf`). `List.copyOf(null)` throws: guard with `x == null ? null : …`
65. Pipeline path filter: exclude by FOLDER (`docs/**`), never by extension (`**/*.png` would also skip a favicon change
    → the website never updates, silently). The push that adds the trigger still runs (old trigger); test with the next
    docs-only push
66. A DynamoDB condition on a MISSING item is simply false (`windowStart > :cutoff`): nothing is written and
    `ALL_OLD` returns an empty item; that's how "never used" is told apart from "full" without a read
67. `type` is a DynamoDB reserved word: use `#type` + `expressionAttributeNames` in update expressions
68. TTL deletion is lazy (often days late): code must still treat an expired window as empty itself
69. `addResource('demo')` twice on the same parent fails (duplicate construct): keep the resource in a `const`
70. First POST route: add POST to CORS `allowMethods`, or browsers fail the preflight while curl works
71. Bedrock "is not available for this account … contact AWS Sales" has two causes: a missing Marketplace agreement
    (`get-foundation-model-availability`) or an applied quota of 0 (`service-quotas list-service-quotas`). Check both
72. Anthropic Java SDK core jar is 53 MB / 158 MB unzipped: measure dependency size before adding an SDK to a Lambda
73. SpotBugs EI_EXPOSE_REP only accepts `Map.copyOf`/`List.copyOf` called DIRECTLY in the record constructor
    (`Collections.unmodifiableMap` or a helper returning `Map.copyOf` still fail). `Map.copyOf` rejects null values →
    a helper drops nulls first (`Map.copyOf(JsonMaps.withoutNulls(input))`)
74. SpotBugs EI_EXPOSE_REP also flags an exception stored in a record (exceptions are mutable). `ToolOutcome` keeps a
    String description (`e + " at " + firstStackFrame`) for the log instead
75. A test file's folder must match its `package` line: javac compiles a mismatch silently, IntelliJ marks it red
---

## Commands cheat sheet

```bash
# Deploy = git push (pipeline). Local build + diff before pushing infra changes:
(cd apps/web && npm run build) && (cd services/user-api && mvn package) && cd infra
npx cdk list
npx cdk diff 'UserManagement-Pipeline/beta/UserManagement'
npx cdk deploy UserManagement-Pipeline        # only the pipeline stack itself, only after git push

# Pipeline status / history
aws codepipeline get-pipeline-state --name UserManagement-Pipeline \
  --query 'stageStates[].{Stage:stageName,Status:latestExecution.status}' --output table
aws codepipeline list-pipeline-executions --pipeline-name UserManagement-Pipeline --max-items 3 \
  --query 'pipelineExecutionSummaries[].{Status:status,Commit:sourceRevisions[0].revisionId,Trigger:trigger.triggerType}' --output table

# Stack outputs (beta or prod)
aws cloudformation describe-stacks --stack-name UserManagement-prod \
  --query "Stacks[0].Outputs[].[OutputKey,OutputValue]" --output text

# Verify a commit
git show --stat HEAD
git check-ignore -v <file>

# Logs
aws logs tail /aws/lambda/usermanagement-beta-api --since 10m --format short
aws logs tail /aws/lambda/usermanagement-beta-post-confirmation --since 10m --format short

# DynamoDB
aws dynamodb get-item --table-name usermanagement-beta \
  --key '{"pk":{"S":"USER#<sub>"},"sk":{"S":"PROFILE"}}'

# Invoke Lambda directly with a test event
aws lambda invoke --function-name usermanagement-beta-api \
  --cli-binary-format raw-in-base64-out --payload file:///tmp/event.json /tmp/out.json

# Cognito
aws cognito-idp sign-up --client-id $CLIENT_ID --username "$EMAIL" --password '...' \
  --user-attributes Name=email,Value="$EMAIL" Name=given_name,Value=... Name=family_name,Value=...
aws cognito-idp confirm-sign-up --client-id $CLIENT_ID --username "$EMAIL" --confirmation-code <code>
aws cognito-idp initiate-auth --client-id $CLIENT_ID --auth-flow USER_PASSWORD_AUTH \
  --auth-parameters USERNAME="$EMAIL",PASSWORD='...' --query AuthenticationResult.IdToken --output text

# Decode a JWT payload
jq -R 'split(".")[1] | gsub("-";"+") | gsub("_";"/") | . + ("=" * ((4 - length % 4) % 4)) | @base64d | fromjson' <<< "$ID_TOKEN"

# API Gateway: what is actually deployed in the stage
aws apigateway get-export --rest-api-id <id> --stage-name beta --export-type oas30 out.json && jq '.paths | keys' out.json
aws apigateway create-deployment --rest-api-id <id> --stage-name beta
```

---

## Next

Phase 5 done (trimmed scope) + 5.6b + path filter. Next: Phase 6 (AI assistant via Bedrock: 6.1 quotas, 6.2 chat endpoint, 6.3 chat page, see CLAUDE.md), then a NEW project from this template (README "New project from this template").
