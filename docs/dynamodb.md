# DynamoDB: table design and access patterns

Single table per stage: `usermanagement-<stage>` (`infra/lib/user-management-stack.ts`, `TableV2`).
Keys `pk` / `sk` (strings), one GSI `GSI1` (`gsi1pk` / `gsi1sk`, currently unused), on-demand billing,
PITR and removal policy from the stage config. All access goes through `DynamoDbUserRepository`
(`services/user-api`); endpoints never see `pk` / `sk`.

## Items

### `USER#<sub>` / `PROFILE`

| Attribute | Type | Example | Notes |
|---|---|---|---|
| `pk` | S | `USER#5841a340-…` | Cognito `sub` |
| `sk` | S | `PROFILE` | |
| `type` | S | `User` | |
| `id` | S | `5841a340-…` | = sub |
| `email` | S | `ana@example.com` | Lowercased; Cognito owns uniqueness |
| `firstName` / `lastName` | S | `Ana` / `Silva` | Max 100 chars (gateway model + Java, 5.3) |
| `tier` | S | `FREE` | Enum name; missing or unknown → FREE (fail closed) |
| `tutorialVersion` | N | `2` | Not written at insert; missing = 0; only goes up |
| `createdAt` / `updatedAt` | S | `2026-11-24T20:00:00Z` | ISO-8601 UTC |

### `USER#<sub>` / `USAGE#<feature>` (6.1)

One item per metered feature (e.g. `USAGE#AI_CHAT`). Kept apart from PROFILE: it changes on every metered request,
and each feature has its own window. A missing item means "never used" (or expired and deleted by TTL).

| Attribute | Type | Example | Notes |
|---|---|---|---|
| `pk` / `sk` | S | `USER#5841a340-…` / `USAGE#AI_CHAT` | |
| `type` | S | `Usage` | |
| `feature` | S | `AI_CHAT` | = `QuotaFeature` enum name |
| `used` | N | `2` | Uses in the current window |
| `lastConsumeId` / `lastRefundId` | S | `3f2c…` (UUID) | Operation id of the last consume / refund: makes SDK retries idempotent (see AP7) |
| `windowStart` | N | `1796171255` | Epoch seconds of the FIRST use in this window (numbers compare easily) |
| `expiresAt` | N | `1796776055` | `windowStart + window`: DynamoDB TTL deletes the item some time after this (free) |
| `createdAt` / `updatedAt` | S | `2026-12-02T00:27:35Z` | ISO-8601 UTC |

Limits and window lengths are NOT stored: they live in Java (`QuotaFeature`, per tier), so changing a limit needs no
migration and applies on the next request. `resetAt` = `windowStart + window`.

### `CONFIG#AI` / `SWITCH` (6.4c: the assistant's kill switch)

One item for the whole stage, not per user. **Missing = ON** (nothing to create at deploy time); written only by
hand. Chosen over an SSM parameter because the `ssm` SDK module made the Lambda JAR 49% bigger (11.8 → 17.5 MB).

| Attribute | Type | Example | Notes |
|---|---|---|---|
| `pk` / `sk` | S | `CONFIG#AI` / `SWITCH` | |
| `enabled` | BOOL | `false` | Anything that isn't a BOOL (a typo, a string "false") counts as OFF |

Switch off / on (every Lambda instance follows within 60 s, no deploy):
```bash
aws dynamodb put-item --table-name usermanagement-<stage> \
  --item '{"pk":{"S":"CONFIG#AI"},"sk":{"S":"SWITCH"},"enabled":{"BOOL":false}}'
aws dynamodb delete-item --table-name usermanagement-<stage> --key '{"pk":{"S":"CONFIG#AI"},"sk":{"S":"SWITCH"}}'   # back ON
```

## Current access patterns

| # | Access pattern | Caller | Operation | Key | Condition / options | IAM |
|---|---|---|---|---|---|---|
| AP1 | Create the profile when sign-up is confirmed | `PostConfirmationHandler` → `insert` | PutItem | `USER#<sub>` / `PROFILE` | `attribute_not_exists(pk)`: idempotent on Cognito retries | PutItem |
| AP2 | Get profile / me / tier for gating | `CurrentUser.require` (GetUserProfile, GetMe, GetProDemo) → `findById` | GetItem | `USER#<sub>` / `PROFILE` | `ConsistentRead: true`: a tier change applies on the next request | GetItem |
| AP3 | Update first and last name | `UpdateUserProfile` → `updateName` | UpdateItem | `USER#<sub>` / `PROFILE` | `SET firstName, lastName, updatedAt`; `attribute_exists(pk)`, else 404 | UpdateItem |
| AP4 | Change a user's tier (admin) | By hand (`aws dynamodb update-item`); a Stripe webhook later | UpdateItem | `USER#<sub>` / `PROFILE` | `SET tier`; no API for users | admin only |
| AP5 | SnapStart priming | `beforeCheckpoint` (both functions) | GetItem | `USER#snapstart-priming` / `PROFILE` | Read-only; must never write | GetItem |
| AP6 | Raise tutorial progress | `UpdateTutorialProgress` → `raiseTutorialVersion` | UpdateItem | `USER#<sub>` / `PROFILE` | `attribute_exists(pk) AND (attribute_not_exists(tutorialVersion) OR tutorialVersion < :v)` + `ReturnValuesOnConditionCheckFailure.ALL_OLD` (old item → no-op 204, none → 404) | UpdateItem |
| AP7 | Consume one use of a metered feature (6.1) | `Quotas.consume` → `UsageRepository` | UpdateItem (1–3 calls) | `USER#<sub>` / `USAGE#<feature>` | See "AP7 in detail" below | UpdateItem |
| AP8 | Give a use back when the expensive call failed (6.1) | `Quotas.refund` | UpdateItem | `USER#<sub>` / `USAGE#<feature>` | `SET used = used - :one, lastRefundId = :op`; `used > :zero AND windowStart = :ws AND lastRefundId <> :op` (only the same window; retry-safe like AP7) | UpdateItem |
| AP9 | Read usage for `/me` (6.1) | `GetMe` → `UsageRepository.find` | GetItem per feature | `USER#<sub>` / `USAGE#<feature>` | `ConsistentRead: true`; missing or expired → `used 0`, `resetAt null` | GetItem |
| AP10 | Is the assistant switched on? (6.4c) | `AskAssistant` → `DynamoDbAiSwitch` | GetItem, at most once per 60 s per Lambda instance | `CONFIG#AI` / `SWITCH` | Eventually consistent (half the read cost; the 60 s cache delays more anyway). Missing → ON; not a BOOL → OFF; read error → last value (or ON) | GetItem (already granted) |

IAM today: API function `GetItem` + `UpdateItem` (also covers AP7–AP9: UpdateItem creates a missing USAGE# item);
trigger function `PutItem` + `GetItem`. Table TTL attribute: `expiresAt` (only USAGE# items carry it).

### AP7 in detail: counting uses in a fixed window

The window starts at the first use and lasts `window` (e.g. 7 days); then all uses come back at once. Two requests can
arrive at the same moment, so every step is one conditional write (atomic), never read-then-write.
`cutoff = now - window` (a window that started before `cutoff` has expired).

1. **Count in the current window** (the common case):
   `SET used = used + :one, updatedAt = :now`
   condition `windowStart > :cutoff AND used < :limit`, `ReturnValues ALL_NEW` (new `used`, `windowStart` for the
   response) and `ReturnValuesOnConditionCheckFailure ALL_OLD` (why it failed, without a second read).
2. **Step 1 failed, old item says: window still open and `used >= limit`** → 429 `Quota.Exceeded`,
   `resetAt = windowStart + window`. Stop.
3. **Step 1 failed, no item or window expired** → start a new window:
   `SET used = :one, windowStart = :nowEpoch, expiresAt = :expires, feature = :f, #type = :type,
   createdAt = if_not_exists(createdAt, :now), updatedAt = :now`
   condition `attribute_not_exists(pk) OR windowStart <= :cutoff`. UpdateItem creates the item if it's missing, so no
   PutItem permission is needed.
4. **Step 3 failed** → another request started the window a moment ago: go back to step 1 once.

**Retry-safe (6.1c).** Conditional writes stop two *different* requests from both taking the last use, but not the
SDK retrying the *same* request when DynamoDB applied it and the response was lost (timeout): `used + 1` would run
twice (and a refund `- 1` twice). So each consume gets a fresh UUID `:op` (one per consume, reused by the SDK's
retries), steps 1 and 3 also `SET lastConsumeId = :op`, step 1's condition adds
`(attribute_not_exists(lastConsumeId) OR lastConsumeId <> :op)`, and step 3 also returns `ALL_OLD` on failure.
A failed condition whose old item carries OUR `:op` = our first attempt went through → success, nothing counted again.
Only the last id is kept: a retry is lost only if another consume of the same user and feature lands between the
first attempt and its retry (milliseconds; the chat UI sends one question at a time). Chosen over
`TransactWriteItems` + `ClientRequestToken` (fully general, 10-minute token memory) because transactions can't return
`ALL_NEW` (extra read for the response), cost 2× write units and need `TransactionCanceledException` parsing.

Cost: usually one write (1 write unit); a new window costs two.

## Planned access patterns (suggested keys; settle before writing code)

| # | Access pattern | Operation | Key | Condition / notes |
|---|---|---|---|---|
| P3 | Read and write billing state (Stripe) | GetItem / PutItem | `USER#<sub>` / `BILLING` | Kept apart from `tier`; only the webhook writes it |
| P4 | Find a user by Stripe customer ID (webhook) | Query GSI1 | `gsi1pk = STRIPE#<customerId>`, `gsi1sk = USER#<sub>` | Sparse index: only BILLING items carry gsi1 keys. GSI reads are eventually consistent |
| P5 | Load everything a user owns (account deletion, export) | Query | `pk = USER#<sub>` | Then BatchWriteItem deletes; needs `dynamodb:Query` + `DeleteItem` |
| P6 | Find a user by email (account linking) | — | — | Not in DynamoDB: Cognito `ListUsers` with an email filter, in the PreSignUp trigger |

(P1, tutorial progress, is built: AP6. P2, usage quotas, became AP7–AP9.)

## B2B option (documented Dec 19, NOT built)

Today every item belongs to one person (`pk = USER#<sub>`): right for B2C (individuals pay). If a project's customers
are companies paying for their members, the owner of billing, quotas and data becomes a workspace:

| Item | Key (pk / sk) | Notes |
|---|---|---|
| Workspace settings | `WORKSPACE#<id>` / `SETTINGS` | name, owner, plan (the tier moves here) |
| Membership | `WORKSPACE#<id>` / `MEMBER#<sub>` | role OWNER / ADMIN / MEMBER; GSI1 `USER#<sub>` → "my workspaces" |
| Invitation | `WORKSPACE#<id>` / `INVITATION#<id>` | email, role, `expiresAt` (TTL) |
| Billing, usage | `WORKSPACE#<id>` / `BILLING`, `USAGE#<feature>` | shared subscription + shared quotas |

What changes: every request needs "which workspace + is this user a member with this role" (tenant isolation:
the workspace id comes from the path/claims and is ALWAYS checked against MEMBER#, never trusted from input);
Stripe customer = workspace; deletion = leave vs. delete workspace + ownership transfer; AI tools read workspace
data. Decide B2C vs B2B per project BEFORE its first data model (one-way door).

## Rules for adding a new access pattern

1. **Add a row to the table above before writing code:** pattern, operation, key, condition, IAM.
2. **Key data by its owner:** `pk = USER#<sub>`, `sk = <ENTITY>` or `<ENTITY>#<id>`. A Query on `pk` then returns
   the user's whole item collection (P5).
3. **No Scan in the request path.** If a pattern needs one, it needs a GSI or a different key.
4. **GSI1 only to look up items by another identifier**, and keep it sparse (set `gsi1pk` only on items that need
   it). Overload it with prefixes (`STRIPE#`, `ORG#`…) instead of adding new indexes.
5. **Guard every write with a condition:** `attribute_not_exists(pk)` to create, `attribute_exists(pk)` to update,
   `ADD` plus a limit for counters, "only upwards" comparisons for progress (AP6).
6. **Consistent reads only where read-after-write matters** (tier, quotas). They cost twice as much as eventually
   consistent reads and aren't available on GSIs.
7. **Every item gets `type`, `createdAt`, `updatedAt`.**
8. **Key strings are built only inside the repository** (`userPk(...)`); endpoints never see `pk` / `sk`.
9. **Grant the exact IAM action** for the new operation; a GSI Query also needs the index ARN (`table.grant…`
   covers indexes).
10. **Avoid low-cardinality partition keys** (`TIER#PRO`, `STATUS#ACTIVE`): they create hot partitions. Use a
    reporting export instead.

## Cost note (on-demand)

A strongly consistent GetItem of up to 4 KB = 1 read request unit; a write of up to 1 KB = 1 write request unit.
The profile item is well under 1 KB, so each pattern above costs 1 unit per call.

## Gotchas

- An item `Map.of(...)` in Java holds at most 10 pairs: the insert is at that limit (why `tutorialVersion` isn't
  written at insert). Use `Map.ofEntries(...)` or a `HashMap` when adding attributes.
- `ReturnValuesOnConditionCheckFailure.ALL_OLD` tells you *why* a condition failed (item missing vs. condition
  false) without a second read.
