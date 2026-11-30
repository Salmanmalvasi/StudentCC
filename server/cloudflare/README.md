# StudentCC on Cloudflare Workers and D1

This is the free-plan host for StudentCC's independent class-statistics API.
Workers runs the API and D1 retains contributions across Worker deployments.
The Python/SQLite service remains available for local USB testing or Docker hosting.
Both services implement the same `/health`, `/v1/class-statistics` and
marks contribution contract. The optional academic summary, public class tally and its owner query
described below are currently implemented by this Cloudflare Worker only.

Use a Cloudflare account on the Workers Free plan. A `workers.dev` address is
included, so a paid domain is optional. Free plans have request, database and
storage limits; exceeding them can make requests fail until the quota resets.
Check the current [Workers limits](https://developers.cloudflare.com/workers/platform/limits/)
and [D1 pricing and limits](https://developers.cloudflare.com/d1/platform/pricing/).
This setup does not enable a paid plan, paid add-on, or temporary preview account.

Live endpoint: [https://studentcc-statistics.salmanmalvasi-studentcc.workers.dev/health](https://studentcc-statistics.salmanmalvasi-studentcc.workers.dev/health).
The database is hosted in APAC, and the Worker uses the account
`salmanmalvasi-studentcc.workers.dev` subdomain.

## Set up the persistent service

Node.js 22 or later is required. Run these commands in this `cloudflare` folder:

```sh
npm ci --no-audit --no-fund
npm test
npm run check
npx wrangler login
npx wrangler d1 create studentcc-statistics
```

Sign in to the intended Cloudflare account when prompted. Paste the returned D1
`database_id` into the matching entry in `wrangler.jsonc`. This checkout already contains the deployed database ID. An all-zero ID in
a fresh template is a placeholder and cannot serve production requests. If the database already exists,
use its ID instead of creating a second database.

Apply the schema to that remote database:

```sh
npx wrangler d1 migrations apply studentcc-statistics --remote
```

The Worker verifies Firebase ID tokens with Google's `accounts:lookup` endpoint;
it does not need a Firebase Admin service-account file. Configure these secrets:

```sh
npx wrangler secret put FIREBASE_API_KEY
python3 -c 'import secrets; print(secrets.token_hex(32))' | npx wrangler secret put PARTICIPANT_SECRET
npx wrangler secret put ADMIN_STATS_TOKEN
```

Use the Firebase API key for the same project as the StudentCC Android app.
`FIREBASE_PROJECT_ID` is an ordinary variable in `wrangler.jsonc` and defaults to
`studentcc-16b86`. Enable anonymous authentication in that Firebase project if
StudentCC has no existing Firebase user. If the API key has API restrictions,
allow Identity Toolkit; a restriction to Android package requests alone cannot
serve this server-side call.

Generate `PARTICIPANT_SECRET` once, store a private recovery copy, and keep it
stable. Worker secrets persist across deployments. Changing this secret breaks
matching earlier contributions and academic summaries for updates and withdrawal.
Use a separately generated random token of at least 32 characters for
`ADMIN_STATS_TOKEN` (64 random hex characters are recommended), retain it in a
private password manager, and paste it into Wrangler's secret prompt. It must
differ from `PARTICIPANT_SECRET`; a missing, short or reused token disables the
owner endpoint. Keep the owner token out of Android builds, client configuration,
URLs, screenshots and public logs. Secrets and local
`.dev.vars` files must remain outside Git.

```sh
npm run deploy
```

Wrangler reports the service's HTTPS `workers.dev` URL. Verify the schema and
configuration with that exact URL:

```sh
curl --fail https://studentcc-statistics.YOUR-SUBDOMAIN.workers.dev/health
curl --fail 'https://studentcc-statistics.YOUR-SUBDOMAIN.workers.dev/v1/class-statistics?campus=CH&semesterId=CH20262601&classId=CH-SYNTHETIC-TEST&stage=FINAL_100&marksBasis=100'
```

Health checks that the class and academic summary D1 tables exist and reports
`authMode: production`; it does not return an academic count or individual flag.
A new pool should have `count: 0`, `cgpaAtLeastNineCount: 0`, `status: insufficient_data`, and no mean or SD.
Health does not exercise Firebase authentication: verify one explicit opt-in,
update, and withdrawal from the Android app before considering the full hosted
flow complete.

## Connect StudentCC

From the Android repository, build with the exact HTTPS service URL:

```sh
./gradlew :app:assembleRelease -PstudentccStatsBaseUrl=https://studentcc-statistics.YOUR-SUBDOMAIN.workers.dev
```

StudentCC normal builds default to `https://studentcc-statistics.salmanmalvasi-studentcc.workers.dev`; this property overrides the hosted endpoint.
The initial setup selects sharing as a draft; uploads start only after confirmation.
Earlier local test consent does not opt someone into this hosted service, and
earlier private academic consent does not enable the public class tally. UniCC
continues to use its own source.

## Assessment stages and updates

Complete internal totals use `stage: INTERNAL_60` with `marksBasis: 60`.
Complete final totals use `stage: FINAL_100` with `marksBasis: 100`.
The stages have separate pools even for the same class and participant. Totals
may be fractional and range from zero through the declared basis. Each pool
shows mean and population SD from its first contribution; one contributor has
SD zero. Repeated submissions update the current row and identical retries keep
the modification timestamp. Withdrawal removes that account alias's rows across
both stages and all classes.

Writes require a fresh Firebase bearer token plus the per-account UUID4 alias.
Google checks the actual signature/account state; decoded JWT claims alone never
authorize a write. New anonymous accounts may omit the revocation timestamp;
this means no cutoff, matching the Firebase Admin SDK. A timestamp that is
present must be valid, and authentication predating it is rejected. The database saves HMAC pseudonyms, class metadata and totals,
without raw Firebase UIDs, aliases or VTOP credentials. A stable withdrawal
pseudonym allows deletion across cohorts without scanning every stored class.

## Optional academic summary and owner access

Academic summary participation requires a clear disclosure and explicit opt-in.
The app must explain that it sends whether the participating account's CGPA is
at least 9, that the private StudentCC owner summary counts current participating
sharing identities, and that withdrawal deletes the submitted summary. Existing
marks-only consent does not authorize this new upload. The API does not collect
the flag by itself, and clients must not submit it before the user grants that
disclosed consent.

Participants use the same fresh Firebase ID token and per-account UUID4 alias as
marks contributions:

```http
POST /v1/academic-summary
Authorization: Bearer <Firebase ID token>
X-StudentCC-Participant: <per-account UUID4 alias>
Content-Type: application/json

{"cgpaAtLeastNine":true}
```

The earlier body accepts exactly one field, `cgpaAtLeastNine`, with a JSON boolean
and keeps that summary private. A newly disclosed public-class choice adds the
optional boolean `shareClassTally`:

```json
{"cgpaAtLeastNine":true,"shareClassTally":true}
```

Only these two boolean fields are accepted. `shareClassTally: false`, or omitting
it in the earlier single-field payload, excludes the identity from all public
class tallies while retaining its private academic summary.
Exact CGPA, semester GPA, other academic data, credentials, extra keys, string
flags and numeric flags are rejected with HTTP 422. The acknowledgement contains
no count or individual flag:

```json
{"source":"studentcc","status":"saved"}
```

One purpose-specific HMAC row is retained per Firebase account and its stable
sharing alias. The stored values are its pseudonyms, the threshold boolean,
the class-sharing consent boolean and a timestamp;
raw Firebase UIDs, aliases and exact CGPA are not stored. Retries and refreshed
Firebase tokens update the same row. Identical reposts preserve the timestamp;
changing either boolean updates it. `cgpaAtLeastNine: false` keeps the current summary row but
excludes that identity from the count. Authenticated `DELETE /v1/contributions`
deletes both the marks contributions and the academic summary for that sharing
identity in one transaction, with an additional numeric
`deletedAcademicSummaries` acknowledgement field. Repeated withdrawal is safe.

Only `GET /v1/admin/academic-summary` returns the global aggregate, and it requires the
separate `ADMIN_STATS_TOKEN` as its bearer token. Firebase participant credentials
cannot access it. No query parameters are accepted. Its complete successful
response is:

```json
{"source":"studentcc","cgpaAtLeastNineCount":1,"updatedAt":"2026-11-13T10:00:00.000Z"}
```

The count covers current submitted `true` flags for consenting sharing identities.
It is not a verified count of unique VTOP students: distinct aliases, separate
Firebase accounts or a recreated installation can represent the same person.
`updatedAt` records the last summary insertion, changed flag, changed class-sharing choice or withdrawal,
including removal of the last row. Before any submission it is the migration
initialization timestamp. Public responses and health never include this global
count or an individual academic flag.

## Public class 9+ tally

Every class-statistics GET and marks-contribution POST response contains the
nonnegative integer `cgpaAtLeastNineCount`. It counts contributing sharing
identities with a latest true CGPA-threshold flag and explicit public-class
confirmation. Earlier private academic participation is excluded.

The class is the campus, semester and class ID combination. A participant needs
an accepted course-total contribution in that class, in either assessment stage.
The count deduplicates internal and final records, so it is the same for both
stage queries and can exceed the marks-contributor count of one stage. It counts
reported participating identities, rather than every student enrolled in the
class or independently verified unique people. The existing `updatedAt` in class
statistics remains the selected marks pool's modification timestamp; the tally
is computed from current rows on every uncached request.

Migration `0003_class_academic_tally.sql` adds `share_class_tally`, defaulting to
false on existing academic rows, and a nullable `academic_participant_hash` on
course contributions. The Worker computes the academic-purpose HMAC link from
the authenticated identity when accepting a contribution. Old rows have no
inferred link until the same authenticated identity explicitly confirms new
class-tally sharing; that confirmation links only its earlier accepted course
contributions using the existing withdrawal-purpose HMAC. This lets an upgraded
client retain its marks-upload receipts. Clients cannot supply a link or a class identifier through an
academic-summary request. No Firebase UID, name or exact CGPA is stored for this
join. Withdrawal removes both contributions and the academic row, so public and
private tallies immediately exclude that identity.

The owner can retrieve the aggregate using a private shell environment variable
provided by a password manager; keep its value out of command history:

```sh
curl --fail --header "Authorization: Bearer $ADMIN_STATS_TOKEN" \
  https://studentcc-statistics.salmanmalvasi-studentcc.workers.dev/v1/admin/academic-summary
```

Alternatively, authenticated Wrangler access can query D1 without the HTTP owner
token:

```sh
npx wrangler d1 execute studentcc-statistics --remote --command 'SELECT COUNT(*) AS cgpaAtLeastNineCount FROM academic_summaries WHERE cgpa_at_least_nine=1;'
```

For an existing deployment, apply migrations through `0003_class_academic_tally.sql`, add the
new private secret, and then deploy the reviewed Worker:

```sh
npm test
npm run check
npx wrangler d1 migrations apply studentcc-statistics --remote
npx wrangler secret put ADMIN_STATS_TOKEN
npm run deploy
```

Migration adds tables without changing existing marks rows. The remote migration,
secret write and deployment are separate production actions; local tests and
`npm run check` do not perform them. Use the same database and stable participant
secret so existing updates and withdrawal still match.

Deploy updates to the same Worker and D1 database:

```sh
git pull --ff-only
npm ci --no-audit --no-fund
npm test
npx wrangler d1 migrations apply studentcc-statistics --remote
npm run deploy
```

Do not recreate/delete the database during an update. Back up D1 using its export
or Time Travel facilities as available on your plan, and keep the participant
secret for recovery. The repository's GitHub checks run the Python tests,
container build, Worker tests against local D1, and the Worker bundle dry run.
A passing GitHub check alone does not deploy the service.
