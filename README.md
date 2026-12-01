# User Management (starter)

A reusable starter for a serverless web app on AWS: public landing page, sign-up / sign-in with email + password or
Google, user tiers (FREE / PRO) with a gated page, a first-run tutorial, and a signed-in area with a sidebar.

| Part | Folder | Stack |
|---|---|---|
| Infrastructure + pipeline | `infra/` | AWS CDK (TypeScript), CDK Pipelines: beta → manual approval → prod |
| API + Cognito trigger | `services/user-api/` | Java 21 Lambda (arm64, SnapStart), plain Java, Maven, PMD + SpotBugs gate |
| Web app | `apps/web/` | React 19 + Vite + TypeScript, Amplify auth library, hosted on S3 + CloudFront |
| Docs | `docs/` | [architecture](docs/architecture.svg), [errors](docs/errors.md), [DynamoDB](docs/dynamodb.md), [work log](docs/WORKLOG.md) |

Data lives in one DynamoDB table per stage; identity in one Cognito user pool per stage. Errors are RFC 9457
Problem Details with a stable `code` ([docs/errors.md](docs/errors.md)).

## Build and deploy

Build order matters (CDK synth needs `apps/web/dist` and the JAR):

```sh
(cd apps/web && npm ci && npm run build) \
  && (cd services/user-api && mvn clean package) \
  && (cd infra && npm ci && npx cdk diff UserManagement-Pipeline/beta/UserManagement)
```

- **Deploy = `git push` to `main`.** The pipeline builds, checks (PMD + SpotBugs/FindSecBugs + JUnit), deploys beta, runs a smoke test,
  waits for **PromoteToProd** approval in the CodePipeline console, then deploys prod.
- **Docs-only pushes don't deploy:** if every changed file matches `skipPaths` in `infra/config/pipeline.ts`
  (`docs/**`, `*.md`), the pipeline doesn't start. Keep documentation images in `docs/`.
- Deploy from the laptop only for the pipeline stack itself: `npx cdk deploy UserManagement-Pipeline` (after pushing).
- `cdk diff` without a name only compares the pipeline stack; name a stage: `UserManagement-Pipeline/<stage>/UserManagement`.
- Local frontend against beta: `cd apps/web && scripts/env-from-stack.sh beta && npm run dev`.

## API contract (OpenAPI)

The deployed REST API can be exported as OpenAPI 3:

```sh
aws apigateway get-export --rest-api-id <api-id> --stage-name beta --export-type oas30 openapi.json
jq '.paths | keys' openapi.json
```

`<api-id>` is the first part of the stack's `ApiUrl` output (`https://<api-id>.execute-api…`).

---

## New project from this template

Work through this top to bottom in the copied repo. Everything that names the project lives in a few places.

### 1. Names (code)

- [ ] `infra/config/app.ts`: set `APP.name` (lowercase, used in resource names, e.g. `myapp`), `APP.stackPrefix`
      (e.g. `MyApp`), `APP.tag` (e.g. `my-app`). Every table, user pool, Lambda, API, Cognito domain, SSM path,
      stack and pipeline name is built from these
- [ ] `apps/web/src/brand.ts` (`APP_NAME`) and `apps/web/index.html` (`<title>`)
- [ ] `apps/web/scripts/env-from-stack.sh`: `STACK="<stackPrefix>-${STAGE}"`
- [ ] Optional, cosmetic: rename the Java package `com.usermanagement` (then update both `handler:` strings in
      `infra/lib/user-management-stack.ts` and `groupId` in `pom.xml`), the CDK classes
      `UserManagementStack` / `UserManagementStage`, and their files. Keep construct IDs unless the project is new
      (for a brand-new project nothing is deployed yet, so renaming them is safe)
- [ ] Search for leftovers: `git grep -n -i "usermanagement\|user-management\|User Management"`

### 2. AWS account and GitHub

- [ ] Account id in an env var: `export USER_MGMT_ACCOUNT=<12 digits>` in `~/.zshrc` (rename the variable in
      `infra/config/environments.ts` + `infra/lib/pipeline-stack.ts` if you like)
- [ ] Region: `REGION` in `infra/config/environments.ts`
- [ ] `cdk bootstrap aws://<account>/<region>` (once per account/region)
- [ ] Optional: SonarQube Cloud (free for public repos): sonarcloud.io → log in with GitHub → import the repo →
      Automatic Analysis. A private repo needs a paid plan
- [ ] GitHub repo: create it, push the code, then in the AWS console create a CodeConnections connection to GitHub
      (GitHub App) and put its ARN + `owner/repo` in `infra/config/pipeline.ts`

### 3. Google sign-in (optional; remove the Google provider in the stack to skip it)

- [ ] `config.auth.domainPrefix` must be globally unique per region (default `<APP.name>-<stage>`); change it in
      `environments.ts` if taken
- [ ] Google Cloud: new project + OAuth client (Web). Authorized redirect URIs:
      `https://<domainPrefix>.auth.<region>.amazoncognito.com/oauth2/idpresponse` for each stage.
      Consent screen: External, Testing, add test users
- [ ] Client ID → `googleClientId` in `environments.ts` (public)
- [ ] Client secret → SSM Parameter Store **String** `/<APP.name>/google-client-secret`, created by hand, never in git:
      `aws ssm put-parameter --name /<APP.name>/google-client-secret --type String --value "$SECRET"`
      (read the secret with `read -s SECRET`, don't type it into the command)

### 4. First deploy

- [ ] `cd infra && npx cdk deploy <stackPrefix>-Pipeline` (once; after that every push deploys)
- [ ] Watch the pipeline; approve **PromoteToProd** when beta is green
- [ ] Sign up on the beta `WebUrl` output, confirm the email code, check the profile page
- [ ] Give yourself PRO for testing: `aws dynamodb update-item --table-name <APP.name>-beta --key
      '{"pk":{"S":"USER#<sub>"},"sk":{"S":"PROFILE"}}' --update-expression "SET tier = :t"
      --expression-attribute-values '{":t":{"S":"PRO"}}'`

### 5. Make it yours

- [ ] Replace the demo PRO endpoint (`GetProDemo`, `/v1/demo/pro`, `ProPage`) with the first real feature
- [ ] New data: add the access pattern to [docs/dynamodb.md](docs/dynamodb.md) **before** writing code
- [ ] New error: follow "Adding a new error" in [docs/errors.md](docs/errors.md)
- [ ] Tutorial text: `apps/web/src/tutorial/steps.ts` (bump `CURRENT_TUTORIAL_VERSION` to show it again)
- [ ] Privacy page text: `apps/web/src/pages/PrivacyPage.tsx`

### Before real users (deliberately not done in the template)

Account linking (same email via password and Google = two users today), stop using the root user (IAM Identity
Center), `USER_PASSWORD_AUTH` only on beta, `retainData` / point-in-time recovery / deletion protection on prod,
reproducible JAR, observability (access logs, X-Ray, alarms), infra tests.
See the Phase 5 plan and the hardening backlog in `CLAUDE.md`.
