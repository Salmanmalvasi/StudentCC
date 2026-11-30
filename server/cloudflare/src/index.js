const COHORT_FIELDS = ["campus", "semesterId", "classId", "stage", "marksBasis"];
const CONTRIBUTION_FIELDS = [...COHORT_FIELDS, "courseCode", "total"];
const ACADEMIC_SUMMARY_FIELDS = ["cgpaAtLeastNine", "shareClassTally"];
const ID = /^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$/;
const UUID4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const MAX_BODY = 4096;

class ApiError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

function json(value, status = 200) {
  return new Response(JSON.stringify(value), { status, headers: {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff"
  }});
}

function cohort(value, fields = COHORT_FIELDS) {
  if (!value || typeof value !== "object" || Array.isArray(value)
      || Object.keys(value).some(key => !fields.includes(key))
      || fields.some(key => !Object.hasOwn(value, key))) throw new ApiError(422, "Invalid contribution or cohort parameters");
  const basis = value.marksBasis === "60" ? 60 : value.marksBasis === "100" ? 100 : value.marksBasis;
  if (!["CH", "VL", "AP", "BH"].includes(value.campus) || !ID.test(value.semesterId) || !ID.test(value.classId)
      || typeof value.semesterId !== "string" || typeof value.classId !== "string"
      || !((value.stage === "INTERNAL_60" && basis === 60) || (value.stage === "FINAL_100" && basis === 100))) {
    throw new ApiError(422, "Invalid contribution or cohort parameters");
  }
  return { campus: value.campus, semesterId: value.semesterId, classId: value.classId, stage: value.stage, marksBasis: basis };
}

async function body(request) {
  if (!(request.headers.get("Content-Type") || "").toLowerCase().startsWith("application/json")) {
    throw new ApiError(422, "A JSON contribution is required");
  }
  if (Number(request.headers.get("Content-Length")) > MAX_BODY) throw new ApiError(413, "Contribution is too large");
  const reader = request.body?.getReader();
  if (!reader) throw new ApiError(422, "Invalid contribution or cohort parameters");
  const pieces = []; let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > MAX_BODY) { await reader.cancel(); throw new ApiError(413, "Contribution is too large"); }
    pieces.push(value);
  }
  const bytes = new Uint8Array(size); let offset = 0;
  for (const piece of pieces) { bytes.set(piece, offset); offset += piece.byteLength; }
  try { return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes)); }
  catch { throw new ApiError(422, "Invalid contribution or cohort parameters"); }
}

async function requireEmptyWithdrawalBody(request) {
  // HTTP transports can supply a ReadableStream even for Content-Length: 0.
  // Read only until EOF or the first actual byte; never buffer a withdrawal body.
  const reader = request.body?.getReader();
  if (!reader) return;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) return;
      if (value.byteLength > 0) throw new ApiError(422, "Withdrawal does not accept a body");
    }
  } finally {
    await reader.cancel().catch(() => {});
  }
}

function tokenPayload(token, project) {
  try {
    const parts = token.split(".");
    if (parts.length !== 3 || parts.some(part => !/^[A-Za-z0-9_-]+$/.test(part))) throw new Error();
    const decode = part => JSON.parse(atob(part.replace(/-/g, "+").replace(/_/g, "/")));
    const header = decode(parts[0]), claims = decode(parts[1]), now = Date.now() / 1000;
    if (header.alg !== "RS256" || typeof header.kid !== "string" || !header.kid
        || claims.aud !== project || claims.iss !== `https://securetoken.google.com/${project}`
        || typeof claims.sub !== "string" || !claims.sub || claims.sub.length > 128
        || !Number.isFinite(claims.exp) || claims.exp <= now || !Number.isFinite(claims.iat) || claims.iat > now + 30
        || !Number.isFinite(claims.auth_time) || claims.auth_time > now + 30) throw new Error();
    return claims;
  } catch { throw new ApiError(401, "Invalid or expired Firebase authentication"); }
}

async function authenticate(request, env) {
  const auth = request.headers.get("Authorization") || "", alias = request.headers.get("X-StudentCC-Participant") || "";
  const match = /^Bearer ([^\s]+)$/i.exec(auth);
  if (!match || match[1].length > 8192 || !UUID4.test(alias)) throw new ApiError(401, "A Firebase bearer token and per-account UUID4 alias are required");
  const token = match[1], claims = tokenPayload(token, env.FIREBASE_PROJECT_ID);
  let response;
  try {
    // Google's Auth endpoint verifies the actual token signature and account state.
    // Never trust a locally decoded JWT or an alias alone; tokenPayload only validates the expected claims.
    response = await fetch(`https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${encodeURIComponent(env.FIREBASE_API_KEY)}`, {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ idToken: token }),
      redirect: "manual", signal: AbortSignal.timeout(8000)
    });
  } catch { throw new ApiError(503, "StudentCC authentication is temporarily unavailable"); }
  if (response.status >= 500 || response.status === 429 || (response.status >= 300 && response.status < 400)) throw new ApiError(503, "StudentCC authentication is temporarily unavailable");
  if (!response.ok) throw new ApiError(401, "Invalid or expired Firebase authentication");
  let profile;
  try { profile = (await response.json()).users?.[0]; } catch { throw new ApiError(503, "StudentCC authentication is temporarily unavailable"); }
  if (!profile || profile.localId !== claims.sub || profile.disabled === true) {
    throw new ApiError(401, "Invalid or revoked Firebase authentication");
  }
  // Firebase omits validSince for new anonymous accounts. As in the Admin SDK,
  // absence means no revocation cutoff; present values must remain valid timestamps.
  const validSince = profile.validSince;
  const cutoff = validSince === undefined ? 0 : Number(validSince);
  if ((validSince !== undefined && (typeof validSince !== "string" || !/^\d+$/.test(validSince)))
      || !Number.isSafeInteger(cutoff) || cutoff < 0 || claims.auth_time < cutoff) {
    throw new ApiError(401, "Invalid or revoked Firebase authentication");
  }
  return JSON.stringify(["firebase", env.FIREBASE_PROJECT_ID, profile.localId, alias]);
}

async function authenticateOwner(request, env) {
  const secret = env.ADMIN_STATS_TOKEN;
  if (typeof secret !== "string" || secret.length < 32 || secret === env.PARTICIPANT_SECRET) {
    throw new ApiError(503, "Owner statistics access is not configured");
  }
  const match = /^Bearer ([^\s]+)$/i.exec(request.headers.get("Authorization") || "");
  if (!match || match[1].length > 8192) throw new ApiError(401, "Owner authentication is required");
  // Compare fixed-size digests without exposing the matching prefix of the secret.
  const encoder = new TextEncoder();
  const expected = new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(secret)));
  const supplied = new Uint8Array(await crypto.subtle.digest("SHA-256", encoder.encode(match[1])));
  let difference = 0;
  for (let index = 0; index < expected.length; index++) difference |= expected[index] ^ supplied[index];
  if (difference !== 0) throw new ApiError(401, "Owner authentication is required");
}

function academicSummary(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)
      || !Object.hasOwn(value, "cgpaAtLeastNine")
      || Object.keys(value).some(key => !ACADEMIC_SUMMARY_FIELDS.includes(key))
      || typeof value.cgpaAtLeastNine !== "boolean"
      || (Object.hasOwn(value, "shareClassTally") && typeof value.shareClassTally !== "boolean")) {
    throw new ApiError(422, "Only cgpaAtLeastNine and optional shareClassTally booleans are accepted");
  }
  // Earlier clients confirmed a private tally. Their single-field payload never opts into a public class tally.
  return { flag: value.cgpaAtLeastNine ? 1 : 0, shareClassTally: value.shareClassTally === true ? 1 : 0 };
}

function key(scope) { return JSON.stringify([scope.campus, scope.semesterId, scope.classId, scope.stage, scope.marksBasis]); }
async function pseudonym(env, value) {
  const hmac = await crypto.subtle.importKey("raw", new TextEncoder().encode(env.PARTICIPANT_SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const bytes = await crypto.subtle.sign("HMAC", hmac, new TextEncoder().encode(value));
  return Array.from(new Uint8Array(bytes), item => item.toString(16).padStart(2, "0")).join("");
}
function statisticsQuery(db, cohortKey, scope) {
  // Centre before squaring to preserve small spreads between fractional totals.
  return db.prepare(`WITH pool AS (SELECT total FROM contributions WHERE cohort_key=?),
      pool_mean AS (SELECT AVG(total) AS value FROM pool),
      class_tally AS (SELECT COUNT(DISTINCT summary.participant_hash) AS value
        FROM academic_summaries summary
        JOIN contributions member ON member.academic_participant_hash=summary.participant_hash
        JOIN cohorts class ON class.cohort_key=member.cohort_key
        WHERE class.campus=? AND class.semester_id=? AND class.class_id=?
          AND summary.share_class_tally=1 AND summary.cgpa_at_least_nine=1)
    SELECT COUNT(*) AS count, (SELECT value FROM pool_mean) AS mean,
      AVG((total - (SELECT value FROM pool_mean)) * (total - (SELECT value FROM pool_mean))) AS variance,
      (SELECT value FROM class_tally) AS cgpa_at_least_nine_count,
      (SELECT updated_at FROM cohorts WHERE cohort_key=?) AS updated_at FROM pool`)
    .bind(cohortKey, scope.campus, scope.semesterId, scope.classId, cohortKey);
}
function statistics(scope, row) {
  const count = Number(row?.count || 0);
  const result = { source: "studentcc", ...scope, count, minContributors: 1,
    status: count ? "available" : "insufficient_data", updatedAt: row?.updated_at || null,
    cgpaAtLeastNineCount: Number(row?.cgpa_at_least_nine_count || 0) };
  if (count) {
    result.mean = row.mean;
    result.variance = count === 1 ? 0 : Math.max(0, row.variance);
    result.sd = Math.sqrt(result.variance);
  }
  return result;
}

export default {
  async fetch(request, env) {
    try {
      if (!env.DB || !env.FIREBASE_PROJECT_ID || !env.FIREBASE_API_KEY || (env.PARTICIPANT_SECRET || "").length < 32) {
        throw new ApiError(503, "StudentCC statistics are not configured");
      }
      const url = new URL(request.url);
      if (request.method === "GET" && url.pathname === "/health") {
        await env.DB.prepare(`SELECT cohort_key FROM cohorts UNION ALL SELECT academic_participant_hash FROM contributions
          UNION ALL SELECT CAST(share_class_tally AS TEXT) FROM academic_summaries
          UNION ALL SELECT CAST(singleton AS TEXT) FROM academic_summary_state LIMIT 1`).first();
        return json({ source: "studentcc", status: "ok", authMode: "production" });
      }
      if (request.method === "GET" && url.pathname === "/v1/class-statistics") {
        if (Array.from(url.searchParams.keys()).some((item, index, all) => all.indexOf(item) !== index)) throw new ApiError(422, "Duplicate cohort parameters");
        const scope = cohort(Object.fromEntries(url.searchParams)), cohortKey = key(scope);
        return json(statistics(scope, await statisticsQuery(env.DB, cohortKey, scope).first()));
      }
      if (request.method === "GET" && url.pathname === "/v1/admin/academic-summary") {
        await authenticateOwner(request, env);
        if (url.search) throw new ApiError(422, "Owner statistics do not accept query parameters");
        const row = await env.DB.prepare(`SELECT
          (SELECT COUNT(*) FROM academic_summaries WHERE cgpa_at_least_nine=1) AS count,
          updated_at FROM academic_summary_state WHERE singleton=1`).first();
        if (!row) throw new ApiError(503, "Academic summary statistics are temporarily unavailable");
        return json({ source: "studentcc", cgpaAtLeastNineCount: Number(row.count), updatedAt: row.updated_at });
      }
      const isAcademicSummary = url.pathname === "/v1/academic-summary" && request.method === "POST";
      if (!isAcademicSummary && (url.pathname !== "/v1/contributions" || !["POST", "DELETE"].includes(request.method))) {
        throw new ApiError(404, "Endpoint not found");
      }
      if (url.search) throw new ApiError(422, "Contribution parameters belong in the JSON body");
      const identity = await authenticate(request, env);
      const withdrawalHash = await pseudonym(env, JSON.stringify(["studentcc-withdrawal-v1", identity]));
      const now = new Date().toISOString();
      if (request.method === "DELETE") {
        await requireEmptyWithdrawalBody(request);
        const batch = await env.DB.batch([
          env.DB.prepare("SELECT COUNT(*) AS count FROM contributions WHERE withdrawal_hash=?").bind(withdrawalHash),
          env.DB.prepare("UPDATE cohorts SET updated_at=? WHERE cohort_key IN (SELECT cohort_key FROM contributions WHERE withdrawal_hash=?)").bind(now, withdrawalHash),
          env.DB.prepare("DELETE FROM contributions WHERE withdrawal_hash=?").bind(withdrawalHash),
          env.DB.prepare("SELECT COUNT(*) AS count FROM academic_summaries WHERE withdrawal_hash=?").bind(withdrawalHash),
          env.DB.prepare(`UPDATE academic_summary_state SET updated_at=? WHERE singleton=1
            AND EXISTS (SELECT 1 FROM academic_summaries WHERE withdrawal_hash=?)`).bind(now, withdrawalHash),
          env.DB.prepare("DELETE FROM academic_summaries WHERE withdrawal_hash=?").bind(withdrawalHash)
        ]);
        return json({ source: "studentcc", status: "withdrawn", deletedContributions: batch[0].results[0].count,
          deletedAcademicSummaries: batch[3].results[0].count });
      }
      if (isAcademicSummary) {
        const { flag, shareClassTally } = academicSummary(await body(request));
        const participantHash = await pseudonym(env, JSON.stringify(["studentcc-academic-summary-v1", identity]));
        await env.DB.batch([
          env.DB.prepare(`UPDATE academic_summary_state SET updated_at=? WHERE singleton=1 AND NOT EXISTS
            (SELECT 1 FROM academic_summaries WHERE participant_hash=? AND cgpa_at_least_nine=? AND share_class_tally=?)`)
            .bind(now, participantHash, flag, shareClassTally),
          env.DB.prepare(`INSERT INTO academic_summaries (participant_hash, withdrawal_hash, cgpa_at_least_nine, updated_at, share_class_tally)
            VALUES (?, ?, ?, ?, ?) ON CONFLICT(participant_hash) DO UPDATE
            SET cgpa_at_least_nine=excluded.cgpa_at_least_nine, updated_at=excluded.updated_at,
              share_class_tally=excluded.share_class_tally
            WHERE cgpa_at_least_nine!=excluded.cgpa_at_least_nine OR share_class_tally!=excluded.share_class_tally`)
            .bind(participantHash, withdrawalHash, flag, now, shareClassTally),
          // New explicit class consent can link the same identity's earlier accepted totals.
          // This prevents local "already sent" receipts from hiding valid pre-migration membership.
          env.DB.prepare(`UPDATE contributions SET academic_participant_hash=?
            WHERE withdrawal_hash=? AND ?=1
              AND (academic_participant_hash IS NULL OR academic_participant_hash!=?)`)
            .bind(participantHash, withdrawalHash, shareClassTally, participantHash)
        ]);
        return json({ source: "studentcc", status: "saved" });
      }
      const value = await body(request), scope = cohort(value, CONTRIBUTION_FIELDS), cohortKey = key(scope);
      if (typeof value.courseCode !== "string" || !/^[A-Za-z0-9][A-Za-z0-9_()\-]{0,31}$/.test(value.courseCode)
          || typeof value.total !== "number" || !Number.isFinite(value.total) || value.total < 0 || value.total > scope.marksBasis) {
        throw new ApiError(422, "Invalid contribution or cohort parameters");
      }
      const course = value.courseCode.toUpperCase();
      const participantHash = await pseudonym(env, JSON.stringify(["studentcc-statistics-v1", cohortKey, identity]));
      const academicParticipantHash = await pseudonym(env, JSON.stringify(["studentcc-academic-summary-v1", identity]));
      // D1 batch is a transaction: conflicting classes cannot race a contribution into the wrong course.
      const batch = await env.DB.batch([
        env.DB.prepare("INSERT INTO cohorts VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(cohort_key) DO NOTHING")
          .bind(cohortKey, scope.campus, scope.semesterId, scope.classId, scope.stage, scope.marksBasis, course, now),
        env.DB.prepare(`UPDATE cohorts SET updated_at=? WHERE cohort_key=? AND course_code=? AND NOT EXISTS
          (SELECT 1 FROM contributions WHERE cohort_key=? AND participant_hash=? AND total=? AND academic_participant_hash=?)`)
          .bind(now, cohortKey, course, cohortKey, participantHash, value.total, academicParticipantHash),
        env.DB.prepare(`INSERT INTO contributions (cohort_key, participant_hash, withdrawal_hash, total, academic_participant_hash)
          SELECT ?, ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM cohorts WHERE cohort_key=? AND course_code=?)
          ON CONFLICT(cohort_key, participant_hash) DO UPDATE SET total=excluded.total,
            academic_participant_hash=excluded.academic_participant_hash
          WHERE total!=excluded.total OR academic_participant_hash IS NULL OR academic_participant_hash!=excluded.academic_participant_hash`)
          .bind(cohortKey, participantHash, withdrawalHash, value.total, academicParticipantHash, cohortKey, course),
        env.DB.prepare("SELECT course_code FROM cohorts WHERE cohort_key=?").bind(cohortKey),
        statisticsQuery(env.DB, cohortKey, scope)
      ]);
      if (batch[3].results[0].course_code !== course) throw new ApiError(409, "This VTOP class is already associated with a different course code");
      return json(statistics(scope, batch[4].results[0]));
    } catch (error) {
      return json({ detail: error instanceof ApiError ? error.message : "Class statistics are temporarily unavailable" }, error instanceof ApiError ? error.status : 503);
    }
  }
};
