# Error responses

Every error from the API is RFC 9457 Problem Details (`Content-Type: application/problem+json`), whether
Java or API Gateway produced it.

```json
{
  "type": "about:blank",
  "title": "Validation failed",
  "status": 400,
  "detail": "One or more fields are invalid",
  "code": "Validation.Failed",
  "requestId": "3f2c9a1e-…",
  "errors": [{ "field": "firstName", "code": "Validation.Required", "message": "First name must not be empty" }]
}
```

| Field | Meaning | Rule |
|---|---|---|
| `code` | What went wrong, for **code** (frontend `if`s, tests) | **Contract**: never rename a shipped code; add new ones |
| `title` | Short summary for **humans** | May be reworded any time; never compare it in code |
| `status` | HTTP status | Missing on API Gateway's generic `Request.Failed` / `Server.Error`: use the HTTP status |
| `detail` | Longer explanation of this occurrence | For humans/logs |
| `requestId` | API Gateway `$context.requestId` (= Lambda `getRequestContext().getRequestId()`) | Show it to users; search it in CloudWatch |
| `errors[]` | Per-field problems (Java validation only) | `field` = JSON property name, so the UI can put the message under the right input |

## Codes

### From Java (`services/user-api`)

| Code | Status | Title | Where |
|---|---|---|---|
| `Auth.Unauthorized` | 401 | Not signed in | `RequestIdentity.requireUserId` (no `sub` claim; normally the authorizer answers first) |
| `Tier.Required` | 403 | Upgrade required | `TierCheck.require`: valid user, tier too low → frontend shows the upgrade prompt, NOT sign-in |
| `Quota.Exceeded` | 429 | Limit reached | `Quotas.consume` (6.1): used up the tier's limit for this window; extension field `resetAt` (ISO-8601) → frontend shows "unlocks <resetAt>" / upgrade prompt. Not `Request.Throttled` (gateway rate limit): compare `code`, not the status |
| `Ai.Unavailable` | 503 | Assistant unavailable | `ChatService` (6.2d): the model is throttled / timed out / Bedrock 5xx (`AiUnavailableException`); the question was refunded → frontend: "try again in a moment" |
| `Ai.Disabled` | 503 | Assistant paused | `AskAssistant` (6.4c): kill switch off (item `CONFIG#AI` / `SWITCH`, `enabled` false); checked before the quota, guardrail and model → nothing counted → frontend: "paused, try again later" |
| `Users.NotFound` | 404 | User not found | `CurrentUser` (no `USER#<sub>/PROFILE` item) |
| `Route.NotFound` | 404 | Route not found | `ApiHandler` (route reached the Lambda but has no endpoint) |
| `Request.EmptyBody` | 400 | Request body required | `Json.read` |
| `Request.InvalidJson` | 400 | Invalid JSON | `Json.read` (malformed JSON or wrong field types) |
| `Validation.Failed` | 400 | Validation failed | `Validation.throwIfInvalid`, with `errors[]` |
| `Server.Error` | 500 | Something went wrong | `ApiHandler` catch-all (bug; stack trace in CloudWatch under the requestId) |

Field error codes (inside `errors[]`):

| Code | Meaning | Used by |
|---|---|---|
| `Validation.Required` | Missing or blank | `notBlank` (firstName, lastName, `messages[i].content`); `rule` (`messages` empty/missing) |
| `Validation.TooSmall` | Number below the minimum | `atLeast` (version ≥ 1) |
| `Validation.TooLong` | Text longer than the maximum (after trim) | `maxLength` (firstName, lastName ≤ 100; `messages[i].content` ≤ 2,000); `rule` (`messages` all together ≤ 20,000) |
| `Validation.TooMany` | List longer than the maximum | `rule` (`messages` ≤ 20) |
| `Validation.InvalidValue` | Not one of the allowed values | `rule` (`messages[i].role` must be user/assistant) |
| `Validation.RoleOrder` | Chat roles out of order | `rule` (`messages[i].role`: user, assistant, user… ; `messages`: last must be user) |

Chat field names are JSON paths: `messages`, `messages[2].role`, `messages[2].content` (6.2d-2, `AskAssistant`).

### From API Gateway (`infra/lib/user-management-stack.ts`, `gatewayProblem(...)`)

These never reach Java, so they never have `errors[]`, and their `requestId` is NOT in the Lambda logs (only API
access logs would have it: deferred 5.5). They are sent as `Content-Type: application/json`: API Gateway ignores the
`Content-Type` header parameter on gateway responses and uses the template's media type (body is still Problem Details).

| Code | Status | Title | Gateway response type | When |
|---|---|---|---|---|
| `Auth.Unauthorized` | 401 | Not signed in | `UNAUTHORIZED` | No `Authorization` header, or a token the authorizer can't parse (malformed) |
| `Auth.Forbidden` | 403 | Access denied | `ACCESS_DENIED` | Parseable token that fails verification (expired, wrong pool/signature) |
| `Request.ValidationFailed` | 400 | Invalid request body | `BAD_REQUEST_BODY` | Body fails the API Gateway model (shape) |
| `Route.NotFound` | 404 | Route not found | `MISSING_AUTHENTICATION_TOKEN` | Unknown path/method (REST API's default here is a misleading 403) |
| `Request.Throttled` | 429 | Too many requests | `THROTTLED` | Stage throttling (config `api`) |
| `Request.TooLarge` | 413 | Request too large | `REQUEST_TOO_LARGE` | Body over the API Gateway limit |
| `Server.Timeout` | 504 | Request timed out | `INTEGRATION_TIMEOUT` | Lambda didn't answer in time |
| `Request.Failed` | any 4xx | Request failed | `DEFAULT_4XX` | Any other 4xx (no `status` field) |
| `Server.Error` | any 5xx | Something went wrong | `DEFAULT_5XX` | Any other 5xx (no `status` field) |

## Frontend (`apps/web/src/api.ts`)

- `ApiError.isTierError` = 403 + `code === 'Tier.Required'` → `<UpgradePrompt>`
- `ApiError.isAuthError` = 401 or 403, except tier errors → `signOut('Your session expired…')`.
  Status-based on purpose: also works without a body (`new ApiError(401, null)` when there's no token)
- Forms show `title` + `requestId`, and each `errors[]` entry under the input whose name matches `field`

## Adding a new error

1. Pick a code `Area.Reason` (e.g. `Billing.PaymentRequired`); check it's not in this list
2. Java: `throw ApiException.<kind>(code, title, detail)` (or a new factory in `ApiException`)
3. Test it in `ApiHandlerTest` by asserting `code` (not `title`)
4. If the frontend must react: compare `problem.code` in `api.ts`
5. Add a row here
