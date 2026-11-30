import { afterEach, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFile, readdir, mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
import { fileURLToPath } from "node:url";
import { Miniflare } from "miniflare";
import worker from "../src/index.js";

const SCOPE = { campus: "CH", semesterId: "CH_TEST_SEM", classId: "CH_TEST_CLASS", stage: "INTERNAL_60", marksBasis: 60 };
const FINAL = { ...SCOPE, stage: "FINAL_100", marksBasis: 100 };
const INVALID_CUTOFFS = [null, "", "-1", "invalid", "1.5", {}, [], "9007199254740992", false, 1.5];
const OWNER_TOKEN = "synthetic-owner-token-for-testing-only-64";
const config = JSON.parse(await readFile(new URL("../wrangler.jsonc", import.meta.url), "utf8"));
let mf, db, persistPath;

function token(changes = {}, signature = "verified-test-signature", algorithm = "RS256") {
  const encoded = value => Buffer.from(JSON.stringify(value)).toString("base64url");
  return [encoded({ alg: algorithm, kid: "synthetic-key" }), encoded({
    aud: "test-project", iss: "https://securetoken.google.com/test-project", sub: "synthetic-user",
    iat: Math.floor(Date.now() / 1000) - 10, exp: Math.floor(Date.now() / 1000) + 300, auth_time: 100,
    ...changes
  }), signature].join(".");
}
const bearer = (alias = randomUUID(), jwt = token()) => ({ Authorization: `Bearer ${jwt}`, "X-StudentCC-Participant": alias });

function runtimeOptions(persistPath) {
  return { modules: true, scriptPath: fileURLToPath(new URL("../src/index.js", import.meta.url)),
    compatibilityDate: config.compatibility_date, d1Databases: ["DB"], d1Persist: persistPath,
    outboundService: async request => {
      assert.equal(request.url, "https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=test-key");
      assert.equal(request.method, "POST");
      const jwt = (await request.json()).idToken;
      if (jwt.endsWith("forged-signature")) return Response.json({ error: { message: "INVALID_ID_TOKEN" } }, { status: 400 });
      const claims = JSON.parse(Buffer.from(jwt.split(".")[1], "base64url"));
      if (claims.sub === "auth-outage") return Response.json({}, { status: 503 });
      // Fresh anonymous accounts omit both optional fields in the real accounts:lookup response.
      if (claims.sub === "fresh-anonymous") return Response.json({ users: [{ localId: claims.sub,
        createdAt: "1763035200000", lastLoginAt: "1763035200000" }] });
      if (claims.sub.startsWith("malformed-cutoff-")) return Response.json({ users: [{ localId: claims.sub,
        validSince: INVALID_CUTOFFS[Number(claims.sub.slice("malformed-cutoff-".length))] }] });
      return Response.json({ users: [{ localId: claims.sub === "mismatch" ? "other-user" : claims.sub,
        validSince: claims.sub === "revoked" ? "200" : "1", disabled: claims.sub === "disabled" }] });
    },
    bindings: { FIREBASE_PROJECT_ID: "test-project", FIREBASE_API_KEY: "test-key",
      PARTICIPANT_SECRET: "synthetic-private-secret-for-testing-only", ADMIN_STATS_TOKEN: OWNER_TOKEN } };
}

async function applySchema() {
  db = await mf.getD1Database("DB");
  const directory = new URL("../migrations/", import.meta.url);
  const migrations = (await readdir(directory)).filter(name => name.endsWith(".sql")).sort();
  for (const migration of migrations) {
    const sql = await readFile(new URL(migration, directory), "utf8");
    await db.batch(sql.split(";").map(value => value.trim()).filter(Boolean).map(value => db.prepare(value)));
  }
}
beforeEach(async () => {
  persistPath = undefined;
  mf = new Miniflare(runtimeOptions());
  await applySchema();
});
afterEach(async () => {
  await mf?.dispose();
  if (persistPath) await rm(persistPath, { recursive: true, force: true });
});

async function fetchStats(scope = SCOPE) {
  const response = await mf.dispatchFetch(`https://stats.example/v1/class-statistics?${new URLSearchParams(scope)}`);
  return { response, value: await response.json() };
}
async function submit(total, headers = bearer(), scope = SCOPE, extra = {}) {
  const response = await mf.dispatchFetch("https://stats.example/v1/contributions", { method: "POST",
    headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify({ ...scope, courseCode: "TEST101L", total, ...extra }) });
  return { response, value: await response.json() };
}
async function withdraw(headers) {
  const response = await mf.dispatchFetch("https://stats.example/v1/contributions", { method: "DELETE", headers });
  return { response, value: await response.json() };
}
async function submitAcademic(value, headers = bearer()) {
  const response = await mf.dispatchFetch("https://stats.example/v1/academic-summary", { method: "POST",
    headers: { "Content-Type": "application/json", ...headers }, body: JSON.stringify(value) });
  return { response, value: await response.json() };
}
async function ownerAcademic(headers = { Authorization: `Bearer ${OWNER_TOKEN}` }) {
  const response = await mf.dispatchFetch("https://stats.example/v1/admin/academic-summary", { headers });
  return { response, value: await response.json() };
}

test("public GET shows only an empty cohort without requiring Firebase identity", async () => {
  const { response, value } = await fetchStats();
  assert.equal(response.status, 200, JSON.stringify(value));
  assert.equal(value.count, 0);
  assert.equal(value.cgpaAtLeastNineCount, 0);
  assert.equal(value.minContributors, 1);
  assert.equal(value.updatedAt, null);
  assert.ok(!Object.hasOwn(value, "mean"));
});

test("the first contributor shows a fractional mean and SD zero", async () => {
  const { response, value } = await submit(42.35);
  assert.equal(response.status, 200, JSON.stringify(value));
  assert.equal(value.count, 1);
  assert.equal(value.mean, 42.35);
  assert.equal(value.sd, 0);
  assert.equal(value.status, "available");
});

test("updates replace the same participant row and identical retries preserve timestamp", async () => {
  const headers = bearer();
  const first = (await submit(42.35, headers)).value;
  const retry = (await submit(42.35, headers)).value;
  assert.equal(retry.updatedAt, first.updatedAt);
  const updated = (await submit(50.25, headers)).value;
  assert.equal(updated.mean, 50.25);
  assert.equal(updated.count, 1);
  assert.equal((await fetchStats()).value.mean, 50.25);
});

test("population SD is correct across concurrent unique contributors", async () => {
  const outcomes = await Promise.all([0, 20, 40, 60].map(value => submit(value)));
  assert.ok(outcomes.every(result => result.response.status === 200));
  const value = (await fetchStats()).value;
  assert.equal(value.count, 4);
  assert.equal(value.mean, 30);
  assert.equal(value.variance, 500);
  assert.ok(Math.abs(value.sd - Math.sqrt(500)) < 1e-9);
});

test("/60 internal and /100 final pools remain separate, both visible at one contributor", async () => {
  const headers = bearer();
  await submit(42.35, headers);
  const final = await submit(82.75, headers, FINAL);
  assert.equal(final.response.status, 200);
  assert.equal(final.value.marksBasis, 100);
  assert.equal(final.value.count, 1);
  assert.equal(final.value.mean, 82.75);
  assert.equal(final.value.sd, 0);
  assert.equal((await fetchStats()).value.mean, 42.35);
  assert.equal((await fetchStats(FINAL)).value.mean, 82.75);
});

test("final scores up to 100 are accepted while values above the declared basis fail", async () => {
  assert.equal((await submit(100, bearer(), FINAL)).response.status, 200);
  for (const [total, scope] of [[60.01, SCOPE], [100.01, FINAL], [-1, FINAL]]) {
    assert.equal((await submit(total, bearer(), scope)).response.status, 422);
  }
  assert.equal((await submit(80, bearer(), { ...SCOPE, marksBasis: 100 })).response.status, 422);
});

test("withdrawal removes both stages and is idempotent", async () => {
  const headers = bearer();
  await submit(42, headers);
  await submit(82, headers, FINAL);
  assert.equal((await withdraw(headers)).value.deletedContributions, 2);
  assert.equal((await withdraw(headers)).value.deletedContributions, 0);
  assert.equal((await fetchStats()).value.count, 0);
  assert.equal((await fetchStats(FINAL)).value.count, 0);
});

test("aliases under the same Firebase user have independent contributions and withdrawal", async () => {
  const first = bearer(), second = bearer();
  await submit(40, first);
  await submit(50, second);
  assert.equal((await withdraw(first)).value.deletedContributions, 1);
  assert.equal((await fetchStats()).value.mean, 50);
  assert.equal((await fetchStats()).value.count, 1);
});

test("cohorts from a different semester never share contributors", async () => {
  await submit(40);
  const other = { ...SCOPE, semesterId: "CH_OTHER_SEM" };
  assert.equal((await fetchStats(other)).value.count, 0);
  await submit(50, bearer(), other);
  assert.equal((await fetchStats()).value.mean, 40);
});

test("a conflicting course code cannot change the existing pool", async () => {
  await submit(40);
  assert.equal((await submit(50, bearer(), SCOPE, { courseCode: "OTHER101L" })).response.status, 409);
  assert.equal((await fetchStats()).value.count, 1);
});

test("forged signatures, unsigned tokens, wrong projects, revocation and disabled accounts fail closed", async () => {
  const invalid = [token({}, "forged-signature"), token({}, "signature", "none"), token({ aud: "other-project" }),
    token({ sub: "revoked" }), token({ sub: "disabled" }), token({ sub: "mismatch" }), token({ exp: 1 })];
  for (const jwt of invalid) assert.equal((await submit(40, bearer(randomUUID(), jwt))).response.status, 401);
  assert.equal((await fetchStats()).value.count, 0);
});

test("unsigned aliases and university identifiers never authorize writes", async () => {
  assert.equal((await submit(40, { "X-StudentCC-Participant": randomUUID() })).response.status, 401);
  assert.equal((await submit(40, bearer("24BCE9999"))).response.status, 401);
});

test("unknown fields and nonnumeric totals are rejected without exposing values", async () => {
  const result = await submit(40, bearer(), SCOPE, { password: "PRIVATE_TEST_VALUE" });
  assert.equal(result.response.status, 422);
  assert.ok(!JSON.stringify(result.value).includes("PRIVATE_TEST_VALUE"));
  assert.equal((await submit("40")).response.status, 422);
  assert.equal((await submit(true)).response.status, 422);
});

test("authentication outages return retryable status and create no contribution", async () => {
  assert.equal((await submit(40, bearer(randomUUID(), token({ sub: "auth-outage" })))).response.status, 503);
  assert.equal((await fetchStats()).value.count, 0);
});

test("the database stores HMAC pseudonyms rather than raw account aliases or Firebase UIDs", async () => {
  const alias = randomUUID();
  await submit(40, bearer(alias));
  const rows = await db.prepare("SELECT * FROM contributions").all();
  const saved = JSON.stringify(rows);
  assert.ok(!saved.includes(alias));
  assert.ok(!saved.includes("synthetic-user"));
  assert.match(rows.results[0].participant_hash, /^[a-f0-9]{64}$/);
  assert.match(rows.results[0].withdrawal_hash, /^[a-f0-9]{64}$/);
});

test("D1 persists both stages across Worker restart, retaining update and withdrawal identities", async () => {
  await mf.dispose();
  persistPath = await mkdtemp(join(tmpdir(), "studentcc-d1-"));
  mf = new Miniflare(runtimeOptions(persistPath));
  await applySchema();
  const headers = bearer();
  assert.equal((await submit(42.35, headers)).response.status, 200);
  assert.equal((await submit(82.75, headers, FINAL)).response.status, 200);
  await mf.dispose();
  mf = new Miniflare(runtimeOptions(persistPath));
  db = await mf.getD1Database("DB");
  assert.equal((await fetchStats()).value.mean, 42.35);
  assert.equal((await fetchStats(FINAL)).value.mean, 82.75);
  assert.equal((await submit(87.2, headers, FINAL)).value.count, 1);
  assert.equal((await fetchStats(FINAL)).value.mean, 87.2);
  assert.equal((await withdraw(headers)).value.deletedContributions, 2);
  assert.equal((await fetchStats()).value.count, 0);
  assert.equal((await fetchStats(FINAL)).value.count, 0);
});

test("fractional totals close together retain their population spread", async () => {
  const totals = [82.750001, 82.750003, 82.750005];
  for (const total of totals) assert.equal((await submit(total, bearer(), FINAL)).response.status, 200);
  const stats = (await fetchStats(FINAL)).value;
  const mean = totals.reduce((sum, total) => sum + total, 0) / totals.length;
  const variance = totals.reduce((sum, total) => sum + (total - mean) ** 2, 0) / totals.length;
  assert.ok(Math.abs(stats.mean - mean) < 1e-12);
  assert.ok(Math.abs(stats.variance - variance) < 1e-18, JSON.stringify(stats));
});

test("concurrent retries of one contributor keep exactly one current total", async () => {
  const headers = bearer();
  const totals = [40.25, 45.75, 50.5, 55.25];
  const responses = await Promise.all(totals.map(total => submit(total, headers)));
  assert.ok(responses.every(result => result.response.status === 200));
  const stats = (await fetchStats()).value;
  assert.equal(stats.count, 1);
  assert.ok(totals.includes(stats.mean));
});

test("invalid query, oversized JSON and withdrawal bodies cannot alter stored totals", async () => {
  const headers = bearer();
  await submit(40, headers);
  const duplicate = await mf.dispatchFetch(`https://stats.example/v1/class-statistics?${new URLSearchParams(SCOPE)}&marksBasis=100`);
  assert.equal(duplicate.status, 422);
  const withQuery = await mf.dispatchFetch("https://stats.example/v1/contributions?campus=CH", { method: "DELETE", headers });
  assert.equal(withQuery.status, 422);
  const withBody = await mf.dispatchFetch("https://stats.example/v1/contributions", { method: "DELETE", headers, body: "invalid" });
  assert.equal(withBody.status, 422);
  const oversized = await submit(40, headers, SCOPE, { courseCode: "x".repeat(5000) });
  assert.equal(oversized.response.status, 413);
  assert.equal((await fetchStats()).value.count, 1);
  assert.equal((await fetchStats()).value.mean, 40);
});

test("health confirms the migrated D1 schema exists", async () => {
  const healthy = await mf.dispatchFetch("https://stats.example/health");
  assert.equal(healthy.status, 200);
  await db.prepare("DROP TABLE contributions").run();
  await db.prepare("DROP TABLE cohorts").run();
  const unmigrated = await mf.dispatchFetch("https://stats.example/health");
  assert.equal(unmigrated.status, 503);
});


test("fresh anonymous accounts without a revocation timestamp can contribute and withdraw", async () => {
  const headers = bearer(randomUUID(), token({ sub: "fresh-anonymous" }));
  const added = await submit(42.35, headers);
  assert.equal(added.response.status, 200, JSON.stringify(added.value));
  assert.equal(added.value.count, 1);
  assert.equal(added.value.mean, 42.35);
  assert.equal((await withdraw(headers)).value.deletedContributions, 1);
});

test("present malformed revocation cutoffs are rejected while genuine revoked accounts remain rejected", async () => {
  for (let index = 0; index < INVALID_CUTOFFS.length; index++) {
    const headers = bearer(randomUUID(), token({ sub: `malformed-cutoff-${index}` }));
    assert.equal((await submit(40, headers)).response.status, 401, `malformed cutoff case ${index}`);
  }
  assert.equal((await submit(40, bearer(randomUUID(), token({ sub: "revoked" })))).response.status, 401);
  assert.equal((await fetchStats()).value.count, 0);
});

test("an explicit empty DELETE body and Content-Length zero can withdraw both stages", async () => {
  const headers = bearer();
  await submit(42.35, headers);
  await submit(82.75, headers, FINAL);
  const response = await mf.dispatchFetch("https://stats.example/v1/contributions", {
    method: "DELETE", headers: { ...headers, "Content-Length": "0" }, body: ""
  });
  const value = await response.json();
  assert.equal(response.status, 200, JSON.stringify(value));
  assert.equal(value.deletedContributions, 2);
  assert.equal((await fetchStats()).value.count, 0);
  assert.equal((await fetchStats(FINAL)).value.count, 0);
});

test("withdrawal rejects actual nonempty content and leaves both stages intact", async () => {
  const headers = bearer();
  await submit(42.35, headers);
  await submit(82.75, headers, FINAL);
  for (const body of [" ", "{}", "x".repeat(65536)]) {
    const response = await mf.dispatchFetch("https://stats.example/v1/contributions", { method: "DELETE", headers, body });
    assert.equal(response.status, 422);
  }
  assert.equal((await fetchStats()).value.count, 1);
  assert.equal((await fetchStats(FINAL)).value.count, 1);
});


test("a transport-provided empty ReadableStream is accepted for withdrawal", async context => {
  const headers = bearer();
  await submit(42.35, headers);
  await submit(82.75, headers, FINAL);
  // Directly preserve the zero-byte body stream that Miniflare's HTTP proxy strips.
  const request = new Request("https://stats.example/v1/contributions", {
    method: "DELETE", headers: { ...headers, "Content-Length": "0" }, body: new Uint8Array(0)
  });
  assert.ok(request.body instanceof ReadableStream);
  context.mock.method(globalThis, "fetch", async (url, options) => {
    assert.equal(url, "https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=test-key");
    assert.equal(options.method, "POST");
    assert.equal(JSON.parse(options.body).idToken, headers.Authorization.slice("Bearer ".length));
    return Response.json({ users: [{ localId: "synthetic-user" }] });
  });
  const response = await worker.fetch(request, { ...runtimeOptions().bindings, DB: db });
  const value = await response.json();
  assert.equal(response.status, 200, JSON.stringify(value));
  assert.equal(value.deletedContributions, 2);
  assert.equal((await fetchStats()).value.count, 0);
  assert.equal((await fetchStats(FINAL)).value.count, 0);
});

test("owner academic summary starts at zero and exposes only its aggregate contract", async () => {
  const { response, value } = await ownerAcademic();
  assert.equal(response.status, 200, JSON.stringify(value));
  assert.deepEqual(Object.keys(value).sort(), ["cgpaAtLeastNineCount", "source", "updatedAt"]);
  assert.equal(value.source, "studentcc");
  assert.equal(value.cgpaAtLeastNineCount, 0);
  assert.ok(Number.isFinite(Date.parse(value.updatedAt)));
  assert.equal(response.headers.get("Cache-Control"), "no-store");
});

test("academic summaries require genuine Firebase authentication and a UUID4 sharing alias", async () => {
  const invalid = [{}, { "X-StudentCC-Participant": randomUUID() }, bearer("24BCE9999"),
    bearer(randomUUID(), token({}, "forged-signature")), bearer(randomUUID(), token({ aud: "other-project" })),
    bearer(randomUUID(), token({ sub: "revoked" })), bearer(randomUUID(), token({ sub: "disabled" })),
    bearer(randomUUID(), token({ sub: "mismatch" })), bearer(randomUUID(), token({ exp: 1 }))];
  for (const headers of invalid) {
    assert.equal((await submitAcademic({ cgpaAtLeastNine: true }, headers)).response.status, 401);
  }
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 0);
  const outage = bearer(randomUUID(), token({ sub: "auth-outage" }));
  assert.equal((await submitAcademic({ cgpaAtLeastNine: true }, outage)).response.status, 503);
  assert.equal((await submitAcademic({ cgpaAtLeastNine: true }, bearer(randomUUID(), token({ sub: "fresh-anonymous" })))).response.status, 200);
});

test("owner academic access rejects public requests, Firebase credentials and incorrect secrets", async () => {
  await submitAcademic({ cgpaAtLeastNine: true });
  for (const headers of [{}, bearer(), { Authorization: "Bearer wrong-owner-token" },
    { Authorization: `Bearer ${runtimeOptions().bindings.PARTICIPANT_SECRET}` },
    { Authorization: `Bearer ${OWNER_TOKEN}x` }]) {
    const result = await ownerAcademic(headers);
    assert.equal(result.response.status, 401);
    assert.deepEqual(Object.keys(result.value), ["detail"]);
    assert.ok(!JSON.stringify(result.value).includes(OWNER_TOKEN));
  }
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
});

test("owner academic access fails closed without a distinct strong owner secret", async () => {
  for (const secret of [undefined, "short", runtimeOptions().bindings.PARTICIPANT_SECRET]) {
    const response = await worker.fetch(new Request("https://stats.example/v1/admin/academic-summary", {
      headers: { Authorization: `Bearer ${OWNER_TOKEN}` }
    }), { ...runtimeOptions().bindings, ADMIN_STATS_TOKEN: secret, DB: db });
    assert.equal(response.status, 503);
    assert.deepEqual(Object.keys(await response.json()), ["detail"]);
  }
  const query = await mf.dispatchFetch("https://stats.example/v1/admin/academic-summary?cgpa=9.5", {
    headers: { Authorization: `Bearer ${OWNER_TOKEN}` }
  });
  assert.equal(query.status, 422);
});

test("academic retries and renewed Firebase tokens keep one row and preserve identical timestamps", async () => {
  const alias = randomUUID(), headers = bearer(alias);
  const first = await submitAcademic({ cgpaAtLeastNine: true }, headers);
  assert.equal(first.response.status, 200, JSON.stringify(first.value));
  assert.deepEqual(first.value, { source: "studentcc", status: "saved" });
  const sentinel = "2001-01-01T00:00:00.000Z";
  await db.prepare("UPDATE academic_summary_state SET updated_at=?").bind(sentinel).run();
  await db.prepare("UPDATE academic_summaries SET updated_at=?").bind(sentinel).run();
  const renewed = bearer(alias, token({ iat: Math.floor(Date.now() / 1000) - 5 }));
  const retries = await Promise.all(Array.from({ length: 6 }, () => submitAcademic({ cgpaAtLeastNine: true }, renewed)));
  assert.ok(retries.every(result => result.response.status === 200));
  const rows = (await db.prepare("SELECT * FROM academic_summaries").all()).results;
  assert.equal(rows.length, 1);
  assert.equal(rows[0].updated_at, sentinel);
  const aggregate = (await ownerAcademic()).value;
  assert.equal(aggregate.cgpaAtLeastNineCount, 1);
  assert.equal(aggregate.updatedAt, sentinel);
});

test("academic false updates remove an identity from the count and later true updates restore it", async () => {
  const first = bearer(), other = bearer();
  await submitAcademic({ cgpaAtLeastNine: true }, first);
  await submitAcademic({ cgpaAtLeastNine: true }, other);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 2);
  await db.prepare("UPDATE academic_summary_state SET updated_at='2001-01-01T00:00:00.000Z'").run();
  await submitAcademic({ cgpaAtLeastNine: false }, first);
  const changed = (await ownerAcademic()).value;
  assert.equal(changed.cgpaAtLeastNineCount, 1);
  assert.notEqual(changed.updatedAt, "2001-01-01T00:00:00.000Z");
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 2);
  await submitAcademic({ cgpaAtLeastNine: true }, first);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 2);
});

test("academic identity includes the Firebase account and its per-account sharing alias", async () => {
  const alias = randomUUID();
  const headers = [bearer(alias), bearer(), bearer(alias, token({ sub: "other-user" }))];
  const outcomes = await Promise.all(headers.map(value => submitAcademic({ cgpaAtLeastNine: true }, value)));
  assert.ok(outcomes.every(result => result.response.status === 200));
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 3);
  assert.equal((await withdraw(headers[0])).value.deletedAcademicSummaries, 1);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 2);
});

test("academic payload validation rejects all data except one boolean without retaining rejected values", async () => {
  const headers = bearer();
  const invalid = [{}, [], null, true, 9.5, "true", { cgpaAtLeastNine: "true" }, { cgpaAtLeastNine: 1 },
    { cgpaAtLeastNine: null }, { cgpaAtLeastNine: true, cgpa: 9.87 }, { cgpa: 9.87 },
    { cgpaAtLeastNine: true, semesterGpa: 9.87 }, { cgpaAtLeastNine: true, password: "PRIVATE_ACADEMIC_VALUE" }];
  for (const value of invalid) {
    const result = await submitAcademic(value, headers);
    assert.equal(result.response.status, 422, JSON.stringify(value));
    assert.deepEqual(Object.keys(result.value), ["detail"]);
    assert.ok(!JSON.stringify(result.value).includes("PRIVATE_ACADEMIC_VALUE"));
    assert.ok(!JSON.stringify(result.value).includes("9.87"));
  }
  for (const [body, contentType, status] of [["{", "application/json", 422],
    ["{\"cgpaAtLeastNine\":true}", "text/plain", 422], ["x".repeat(5000), "application/json", 413]]) {
    const response = await mf.dispatchFetch("https://stats.example/v1/academic-summary", { method: "POST",
      headers: { ...headers, "Content-Type": contentType }, body });
    assert.equal(response.status, status);
  }
  const query = await mf.dispatchFetch("https://stats.example/v1/academic-summary?cgpa=9.87", { method: "POST",
    headers: { ...headers, "Content-Type": "application/json" }, body: JSON.stringify({ cgpaAtLeastNine: true }) });
  assert.equal(query.status, 422);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 0);
});

test("academic database rows retain only the boolean, timestamps and purpose-specific HMAC pseudonyms", async () => {
  const alias = randomUUID(), headers = bearer(alias);
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  await submit(42, headers);
  const summary = await db.prepare("SELECT * FROM academic_summaries").first();
  const marks = await db.prepare("SELECT * FROM contributions").first();
  assert.deepEqual(Object.keys(summary).sort(), ["cgpa_at_least_nine", "participant_hash", "share_class_tally", "updated_at", "withdrawal_hash"]);
  assert.equal(summary.cgpa_at_least_nine, 1);
  assert.equal(summary.share_class_tally, 0);
  assert.match(summary.participant_hash, /^[a-f0-9]{64}$/);
  assert.match(summary.withdrawal_hash, /^[a-f0-9]{64}$/);
  assert.notEqual(summary.participant_hash, marks.participant_hash);
  assert.equal(summary.participant_hash, marks.academic_participant_hash);
  assert.equal(summary.withdrawal_hash, marks.withdrawal_hash);
  const serialized = JSON.stringify(summary);
  assert.ok(!serialized.includes(alias));
  assert.ok(!serialized.includes("synthetic-user"));
  assert.ok(!serialized.includes(headers.Authorization));
});

test("private academic flags remain excluded from public class counts and health", async () => {
  const headers = bearer();
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  const contribution = await submit(42, headers);
  const health = await mf.dispatchFetch("https://stats.example/health");
  assert.equal(health.status, 200);
  const healthValue = await health.json();
  assert.ok(!JSON.stringify(healthValue).includes("cgpa"));
  assert.ok(!JSON.stringify(healthValue).includes("academic"));
  for (const value of [(await fetchStats()).value, contribution.value]) {
    assert.equal(value.cgpaAtLeastNineCount, 0);
    assert.ok(!Object.hasOwn(value, "cgpaAtLeastNine"));
    assert.ok(!JSON.stringify(value).includes("academic"));
  }
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
  for (const path of ["/v1/academic-summary", "/v1/admin/academic-summary/public"]) {
    assert.equal((await mf.dispatchFetch(`https://stats.example${path}`)).status, 404);
  }
});

test("withdrawal deletes academic and marks data atomically while preserving other identities", async () => {
  const first = bearer(), other = bearer();
  await submitAcademic({ cgpaAtLeastNine: true }, first);
  await submitAcademic({ cgpaAtLeastNine: true }, other);
  await submit(42, first);
  await submit(82, first, FINAL);
  await submit(50, other);
  const deleted = await withdraw(first);
  assert.equal(deleted.response.status, 200);
  assert.equal(deleted.value.deletedContributions, 2);
  assert.equal(deleted.value.deletedAcademicSummaries, 1);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
  assert.equal((await fetchStats()).value.mean, 50);
  assert.equal((await fetchStats(FINAL)).value.count, 0);
  await db.prepare("UPDATE academic_summary_state SET updated_at='2001-01-01T00:00:00.000Z'").run();
  const repeated = await withdraw(first);
  assert.equal(repeated.value.deletedAcademicSummaries, 0);
  assert.equal((await ownerAcademic()).value.updatedAt, "2001-01-01T00:00:00.000Z");
  await withdraw(other);
  const empty = (await ownerAcademic()).value;
  assert.equal(empty.cgpaAtLeastNineCount, 0);
  assert.notEqual(empty.updatedAt, "2001-01-01T00:00:00.000Z");
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 0);
});

test("withdrawal bodies cannot remove an academic summary and false rows can still be withdrawn", async () => {
  const headers = bearer();
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  const rejected = await mf.dispatchFetch("https://stats.example/v1/contributions", { method: "DELETE", headers, body: "{}" });
  assert.equal(rejected.status, 422);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
  await submitAcademic({ cgpaAtLeastNine: false }, headers);
  assert.equal((await withdraw(headers)).value.deletedAcademicSummaries, 1);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 0);
});

test("academic summaries persist across Worker restart and retain update and withdrawal identity", async () => {
  await mf.dispose();
  persistPath = await mkdtemp(join(tmpdir(), "studentcc-academic-d1-"));
  mf = new Miniflare(runtimeOptions(persistPath));
  await applySchema();
  const headers = bearer();
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  const initial = (await ownerAcademic()).value;
  await mf.dispose();
  mf = new Miniflare(runtimeOptions(persistPath));
  db = await mf.getD1Database("DB");
  assert.deepEqual((await ownerAcademic()).value, initial);
  await submitAcademic({ cgpaAtLeastNine: false }, headers);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 1);
  assert.equal((await withdraw(headers)).value.deletedAcademicSummaries, 1);
});

test("health fails if the academic migration has not been applied", async () => {
  await db.prepare("DROP TABLE academic_summaries").run();
  const response = await mf.dispatchFetch("https://stats.example/health");
  assert.equal(response.status, 503);
  assert.deepEqual(Object.keys(await response.json()), ["detail"]);
});

test("class tally requires explicit confirmation and a valid contribution in that class", async () => {
  const headers = bearer();
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  await submit(42, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: false }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  // A legacy private-only submission must never turn a private flag into a public one.
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
});

test("class tally deduplicates both stages and can exceed a single stage's contributor count", async () => {
  const both = bearer(), finalOnly = bearer(), privateOnly = bearer();
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, both);
  await submit(42, both);
  await submit(82, both, FINAL);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, finalOnly);
  await submit(92, finalOnly, FINAL);
  await submitAcademic({ cgpaAtLeastNine: true }, privateOnly);
  await submit(72, privateOnly, FINAL);
  const internal = (await fetchStats()).value, final = (await fetchStats(FINAL)).value;
  assert.equal(internal.count, 1);
  assert.equal(final.count, 3);
  assert.equal(internal.cgpaAtLeastNineCount, 2);
  assert.equal(final.cgpaAtLeastNineCount, 2);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 3);
});

test("class tally retries, threshold changes and withdrawal retain one latest identity", async () => {
  const alias = randomUUID(), headers = bearer(alias), other = bearer();
  await submit(42, headers);
  await submit(82, headers, FINAL);
  await submit(50, other);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, other);
  const sentinel = "2001-01-01T00:00:00.000Z";
  await db.prepare("UPDATE academic_summaries SET updated_at=?").bind(sentinel).run();
  await db.prepare("UPDATE academic_summary_state SET updated_at=?").bind(sentinel).run();
  const renewed = bearer(alias, token({ iat: Math.floor(Date.now() / 1000) - 5 }));
  const retries = await Promise.all(Array.from({ length: 4 }, () => submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, renewed)));
  assert.ok(retries.every(result => result.response.status === 200));
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 2);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 2);
  assert.equal((await ownerAcademic()).value.updatedAt, sentinel);
  await submitAcademic({ cgpaAtLeastNine: false, shareClassTally: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  assert.equal((await fetchStats(FINAL)).value.cgpaAtLeastNineCount, 1);
  const deleted = await withdraw(other);
  assert.equal(deleted.value.deletedContributions, 1);
  assert.equal(deleted.value.deletedAcademicSummaries, 1);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  await withdraw(headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await fetchStats(FINAL)).value.cgpaAtLeastNineCount, 0);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 0);
});

test("public class tallies isolate campus, semester, class and participant identities", async () => {
  const alias = randomUUID(), headers = bearer(alias);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  await submit(42, headers);
  for (const scope of [{ ...SCOPE, campus: "VL" }, { ...SCOPE, semesterId: "OTHER_SEM" }, { ...SCOPE, classId: "OTHER_CLASS" }]) {
    const other = bearer();
    await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, other);
    await submit(50, other, scope);
    assert.equal((await fetchStats(scope)).value.cgpaAtLeastNineCount, 1);
    assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  }
  const sameAliasOtherAccount = bearer(alias, token({ sub: "other-user" }));
  await submit(50, sameAliasOtherAccount);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, sameAliasOtherAccount);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 2);
  await withdraw(headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
});

test("class sharing payload rejects nonboolean consent, extra data and caller-provided identity links", async () => {
  const headers = bearer();
  const invalid = [{ shareClassTally: true }, { cgpaAtLeastNine: true, shareClassTally: 1 },
    { cgpaAtLeastNine: true, shareClassTally: "true" }, { cgpaAtLeastNine: true, shareClassTally: null },
    { cgpaAtLeastNine: true, shareClassTally: true, cgpa: 9.87 },
    { cgpaAtLeastNine: true, shareClassTally: true, classId: "OTHER_CLASS" },
    { cgpaAtLeastNine: true, shareClassTally: true, academicParticipantHash: "a".repeat(64) }];
  for (const value of invalid) assert.equal((await submitAcademic(value, headers)).response.status, 422);
  assert.equal((await submit(42, headers, SCOPE, { academicParticipantHash: "a".repeat(64) })).response.status, 422);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM academic_summaries").first()).count, 0);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
});

test("legacy database records default to private consent and have no inferred class link", async () => {
  const summaryHash = "a".repeat(64), withdrawalHash = "b".repeat(64), memberHash = "c".repeat(64);
  const cohortKey = JSON.stringify([SCOPE.campus, SCOPE.semesterId, SCOPE.classId, SCOPE.stage, SCOPE.marksBasis]);
  await db.prepare("INSERT INTO cohorts VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
    .bind(cohortKey, SCOPE.campus, SCOPE.semesterId, SCOPE.classId, SCOPE.stage, SCOPE.marksBasis, "TEST101L", "2001-01-01T00:00:00.000Z").run();
  await db.prepare("INSERT INTO contributions (cohort_key,participant_hash,withdrawal_hash,total) VALUES (?,?,?,?)")
    .bind(cohortKey, memberHash, withdrawalHash, 42).run();
  await db.prepare("INSERT INTO academic_summaries (participant_hash,withdrawal_hash,cgpa_at_least_nine,updated_at) VALUES (?,?,?,?)")
    .bind(summaryHash, withdrawalHash, 1, "2001-01-01T00:00:00.000Z").run();
  assert.equal((await db.prepare("SELECT share_class_tally FROM academic_summaries").first()).share_class_tally, 0);
  assert.equal((await db.prepare("SELECT academic_participant_hash FROM contributions").first()).academic_participant_hash, null);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
});

test("new class confirmation links the authenticated identity's pre-migration contributions", async () => {
  const headers = bearer(), other = bearer();
  await submit(42, headers);
  await submit(82, headers, FINAL);
  await submit(50, other);
  // Simulate accepted pre-migration rows with no academic-purpose link.
  await db.prepare("UPDATE contributions SET academic_participant_hash=NULL").run();
  await submitAcademic({ cgpaAtLeastNine: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM contributions WHERE academic_participant_hash IS NOT NULL").first()).count, 0);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, headers);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 1);
  assert.equal((await fetchStats(FINAL)).value.cgpaAtLeastNineCount, 1);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM contributions WHERE academic_participant_hash IS NOT NULL").first()).count, 2);
  assert.equal((await db.prepare("SELECT COUNT(*) AS count FROM contributions WHERE academic_participant_hash IS NULL").first()).count, 1);
});

test("rejected class course conflicts cannot establish public tally membership", async () => {
  const existing = bearer(), attempted = bearer();
  await submit(42, existing);
  await submitAcademic({ cgpaAtLeastNine: true, shareClassTally: true }, attempted);
  assert.equal((await submit(50, attempted, SCOPE, { courseCode: "OTHER101L" })).response.status, 409);
  assert.equal((await fetchStats()).value.cgpaAtLeastNineCount, 0);
  assert.equal((await fetchStats()).value.count, 1);
  assert.equal((await ownerAcademic()).value.cgpaAtLeastNineCount, 1);
});
