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

## Current access patterns

| # | Access pattern | Caller | Operation | Key | Condition / options | IAM |
|---|---|---|---|---|---|---|
| AP1 | Create the profile when sign-up is confirmed | `PostConfirmationHandler` → `insert` | PutItem | `USER#<sub>` / `PROFILE` | `attribute_not_exists(pk)`: idempotent on Cognito retries | PutItem |
| AP2 | Get profile / me / tier for gating | `CurrentUser.require` (GetUserProfile, GetMe, GetProDemo) → `findById` | GetItem | `USER#<sub>` / `PROFILE` | `ConsistentRead: true`: a tier change applies on the next request | GetItem |
| AP3 | Update first and last name | `UpdateUserProfile` → `updateName` | UpdateItem | `USER#<sub>` / `PROFILE` | `SET firstName, lastName, updatedAt`; `attribute_exists(pk)`, else 404 | UpdateItem |
| AP4 | Change a user's tier (admin) | By hand (`aws dynamodb update-item`); a Stripe webhook later | UpdateItem | `USER#<sub>` / `PROFILE` | `SET tier`; no API for users | admin only |
| AP5 | SnapStart priming | `beforeCheckpoint` (both functions) | GetItem | `USER#snapstart-priming` / `PROFILE` | Read-only; must never write | GetItem |
| AP6 | Raise tutorial progress | `UpdateTutorialProgress` → `raiseTutorialVersion` | UpdateItem | `USER#<sub>` / `PROFILE` | `attribute_exists(pk) AND (attribute_not_exists(tutorialVersion) OR tutorialVersion < :v)` + `ReturnValuesOnConditionCheckFailure.ALL_OLD` (old item → no-op 204, none → 404) | UpdateItem |

IAM today: API function `GetItem` + `UpdateItem`; trigger function `PutItem` + `GetItem`.

## Planned access patterns (suggested keys; settle before writing code)

| # | Access pattern | Operation | Key | Condition / notes |
|---|---|---|---|---|
| P2 | Count usage against a tier quota | UpdateItem | `USER#<sub>` / `USAGE#<feature>` | `ADD used :one` if `used < :limit OR resetAt < :now`; reset the window in the same expression or a second conditional write |
| P3 | Read and write billing state (Stripe) | GetItem / PutItem | `USER#<sub>` / `BILLING` | Kept apart from `tier`; only the webhook writes it |
| P4 | Find a user by Stripe customer ID (webhook) | Query GSI1 | `gsi1pk = STRIPE#<customerId>`, `gsi1sk = USER#<sub>` | Sparse index: only BILLING items carry gsi1 keys. GSI reads are eventually consistent |
| P5 | Load everything a user owns (account deletion, export) | Query | `pk = USER#<sub>` | Then BatchWriteItem deletes; needs `dynamodb:Query` + `DeleteItem` |
| P6 | Find a user by email (account linking) | — | — | Not in DynamoDB: Cognito `ListUsers` with an email filter, in the PreSignUp trigger |

(P1, tutorial progress, is built: AP6.)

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
