# StudentCC statistics server

This is StudentCC's own independent class-statistics service. It runs locally for
development and stores voluntary internal and final-mark contributions separately from the
existing UniCC integration. It neither writes to UniCC nor combines the two
services' samples or averages. The hosted service is deployed on Cloudflare Workers with persistent D1.

Source repository: [Salmanmalvasi/new-serv](https://github.com/Salmanmalvasi/new-serv).
For free hosting, use [Cloudflare Workers and persistent D1](cloudflare/README.md).
The [Docker and HTTPS setup](DEPLOYMENT.md) remains available for a VPS or Docker host.
GitHub runs both backend test suites; deployment requires an authenticated hosting account.

The contract supports complete internal totals out of **60** and final totals out
of **100**, in separate pools. A completed final result never mixes with an
internal-only result.
The Android app must obtain consent and check assessment completeness and course
component compatibility before submitting. The server validates the declared
cohort and numeric total; it does not connect to VTOP or certify that a submitted
mark is an official university result.

## Run locally

Python 3.10 or later is required. Create a virtual environment outside the checkout
and install `requirements-test.txt` for development and verification:

```sh
python3 -m venv /tmp/studentcc-statistics-venv
/tmp/studentcc-statistics-venv/bin/python -m pip install -r requirements-test.txt
/tmp/studentcc-statistics-venv/bin/python -m studentcc_statistics --dev --host 127.0.0.1 --port 8766 --db /tmp/studentcc-statistics-local.sqlite3
```

Run these commands from this repository's root. The Android emulator can
reach the host's loopback server through `http://10.0.2.2:8766`. The application
must keep this cleartext development address out of a production configuration.

For a connected Android phone, keep the server on loopback and forward its port
over USB:

```sh
adb reverse tcp:8766 tcp:8766
```

From the separate StudentCC Android repository's root, build the `local` app variant with
`./gradlew :app:assembleLocal`. It points to `http://127.0.0.1:8766`, permits
cleartext only for local addresses and uses the existing app signing key so an
in-place test installation can preserve account data. The resulting APK is
`app/build/outputs/apk/local/app-local.apk`. Local testing uses no hosted service;
the computer, server process and USB forwarding must remain available.

Normal builds leave the StudentCC statistics endpoint empty. A later hosted
HTTPS endpoint can be configured through the `studentccStatsBaseUrl` Gradle
property. Sharing consent belongs to the account and endpoint, so a local opt-in
does not authorize contributions to a future hosted server.

Development mode is explicitly selected with `--dev`, or with
`STUDENTCC_STATS_AUTH_MODE=development`. It requires a canonical random UUID4 in
`X-StudentCC-Participant` for contributions and withdrawal. This is a locally
generated participant identifier, never a university registration number.
Development mode refuses non-loopback bindings, and HTTP middleware also refuses
non-loopback clients if another runner bypasses the CLI. Forwarded client headers
are not trusted. Request access logs are disabled by the supported CLI.

Without a database argument, the local database defaults outside the repository
to `~/.local/share/studentcc/statistics-dev.sqlite3`. A random development HMAC
secret is saved beside the database with a `.secret` extension. Newly created
database and secret files use owner-only permissions. Keep the database and its
secret together across restarts so the same contributor updates the same row.

## HTTP contract

Every cohort is identified by `campus`, `semesterId`, `classId`, `stage` and
`marksBasis`. Supported campuses are `CH`, `VL`, `AP` and `BH`; this StudentCC
client uses `CH`. Supported pairs are `INTERNAL_60` with `60`, and `FINAL_100` with `100`.
Semester and class identifiers are required and remain distinct from the app's
local Room course IDs.

### Read aggregate statistics

`GET /v1/class-statistics?campus=CH&semesterId=CH20262601&classId=SYNTHETIC_CLASS_1&stage=INTERNAL_60&marksBasis=60`

The endpoint is read-only and needs no participant authentication. Statistics are
shown from the first contributing participant, including samples smaller than five:

```json
{
  "source": "studentcc",
  "campus": "CH",
  "semesterId": "CH20262601",
  "classId": "SYNTHETIC_CLASS_1",
  "stage": "INTERNAL_60",
  "marksBasis": 60,
  "count": 1,
  "minContributors": 1,
  "status": "available",
  "updatedAt": "2026-11-13T12:00:00.000Z",
  "cgpaAtLeastNineCount": 0,
  "mean": 42.35,
  "variance": 0.0,
  "sd": 0.0
}
```

With no contributions, `status` is `insufficient_data`, `count` is zero,
and `mean`, `variance` and `sd` are **omitted**. The default `minContributors` is
one. One participant's mean equals that submitted total, with variance and SD
zero. An unknown cohort returns `updatedAt: null`. A previously populated but withdrawn cohort retains
its last modification timestamp. `updatedAt` always uses an ISO 8601 UTC string
with `Z` when present.

`cgpaAtLeastNineCount` counts the distinct participants with a confirmed public
class tally and a current accepted contribution in this campus, semester and
class. Internal and final contributions from one participant count once. The
class count can exceed the contributor count of one assessment stage, and is
available even when that stage has no marks. Earlier private-only academic
summaries stay excluded until the participant confirms the class tally.

### Academic summary and class tally

`POST /v1/academic-summary` uses the same participant authentication as course
contributions. It accepts only these booleans:

```json
{"cgpaAtLeastNine": true, "shareClassTally": true}
```

The app computes the threshold from an authoritative account-bound VTOP CGPA.
No exact CGPA, name or login details are submitted. Omitting `shareClassTally`
keeps the summary private. A changed flag or consent replaces the previous row;
identical retries preserve the timestamp. Explicit class permission links the
same authenticated participant's previously accepted course contributions.
The acknowledgement is `{"source":"studentcc","status":"saved"}`.

`GET /v1/admin/academic-summary` returns the administrator's global threshold
count. It requires a distinct secret of at least 32 characters in
`Authorization: Bearer <owner secret>` and fails closed when unconfigured.
For the Python service use `STUDENTCC_STATS_ADMIN_TOKEN`; the Worker uses its
`ADMIN_STATS_TOKEN` secret. Public class statistics never return individual
threshold flags, exact CGPA or participant pseudonyms.

### Contribute or update a total

`POST /v1/contributions` requires participant authentication and this JSON body:

```json
{
  "campus": "CH",
  "semesterId": "CH20262601",
  "classId": "SYNTHETIC_CLASS_1",
  "stage": "INTERNAL_60",
  "marksBasis": 60,
  "courseCode": "BCSE101L",
  "total": 42.35
}
```

`total` must be a finite JSON number from zero through its declared basis (60 or 100). Fractions are retained;
StudentCC does not apply UniCC's ceiling to individual contributions. Identity
fields, passwords, VTOP sessions and unknown body fields are rejected. The same
class and semester cannot be submitted with contradictory course codes.

The response uses the same aggregate payload as GET. Each authenticated
participant has at most one current row per cohort. A changed total replaces the
previous total and does not increase the participant count. An identical retry
does not change the stored value or `updatedAt`. SQLite transactions serialize
updates; statistics use the current stored totals, their mean and **population**
variance and standard deviation.

### Withdraw all contributions

`DELETE /v1/contributions` requires the same participant authentication and no
request body. It removes that participant's contributions across every cohort and their academic summary in one transaction:

```json
{"source":"studentcc","status":"withdrawn","deletedContributions":3,"deletedAcademicSummaries":1}
```

The caller must retain the same per-account participant alias and, in production,
the same authenticated Firebase account to update or withdraw its earlier contributions. Withdrawal is
idempotent. Removing the last contribution leaves count zero and no aggregate
values. Cohorts with one through four participants continue showing statistics.

### Status codes

- `200`: successful aggregate query, contribution or withdrawal.
- `401`: missing, invalid or expired participant authentication.
- `403`: a non-loopback client attempts to use development mode.
- `409`: a contribution conflicts with the cohort's existing course code.
- `422`: malformed, unsupported, missing or out-of-range data.
- `413`: an oversized contribution on the Worker.
- `503`: a temporary database or authentication-service failure.

Validation errors do not echo submitted values. `GET /health` reports the service
source, readiness and selected authentication mode. The local OpenAPI schema is
available through `/docs` for inspection.

## Storage and production authentication

The database contains cohort metadata, each participant's latest fractional
total and their boolean academic threshold with class tally permission. Participant IDs are server HMAC-SHA256 pseudonyms scoped to each cohort.
Raw local UUIDs, Firebase UIDs, university IDs, passwords and VTOP cookies are not
stored. Withdrawal derives the pseudonym for each cohort rather than retaining
a raw identity table. Keep the server HMAC secret private and stable.

The minimum is fixed at one, so statistics are available without a configurable
sample gate. Counts remain visible alongside the mean and SD. This prototype does not
provide formal differential privacy or verify academic eligibility of Firebase accounts.

Production is the default mode and fails closed without its configuration. For
a future deployment, install `requirements-production.txt`, configure Firebase
Admin application-default credentials and set:

- `STUDENTCC_STATS_AUTH_MODE=production`
- `STUDENTCC_STATS_FIREBASE_PROJECT_ID` to the intended Firebase project.
- `STUDENTCC_STATS_PARTICIPANT_SECRET` to a private, persistent secret of at least
  32 characters.
- `STUDENTCC_STATS_DB` to the server's owned persistent SQLite database.

Production writes and withdrawals require both `Authorization: Bearer <Firebase
ID token>` and a canonical random per-account UUID4 alias in
`X-StudentCC-Participant`. The Admin SDK checks the signature, audience/project,
issuer, expiration and revocation before accepting the alias. An unsigned alias
alone never authorizes a production request. The identity pair keeps withdrawal
separate for different local accounts even if they share an install-wide Firebase
anonymous UID. Counts represent pseudonymous contributors; they are not verified
unique VTOP students. Configure HTTPS and production hosting separately when launching is
explicitly authorized; no domain or hosting account is required for local work.

## Tests

The free-host Worker has its own D1 tests and bundle check:

```sh
cd cloudflare
npm ci --no-audit --no-fund
npm test
npm run check
```


From this directory:

```sh
/tmp/studentcc-statistics-venv/bin/python -m pytest -q
```

The API tests use synthetic classes and random local participants. They verify
fractional means and population SD, replacement and identical retries, concurrent
submissions, cohort separation, first-contributor statistics, withdrawal,
pseudonym-only storage, restart persistence, input and authentication rejection,
loopback enforcement, /100 boundaries and isolation, distinct class counts across assessment stages,
private/public consent separation, threshold changes and academic withdrawal, preservation of existing /60
rows during a schema migration, production token verification behavior, owner-only newly
created files and redacted validation/database errors. No live university data or
external writes are used.
