from contextlib import contextmanager
from datetime import datetime, timezone
import hashlib
import hmac
import json
import math
import os
from pathlib import Path
import sqlite3

from .models import AcademicSummary, Cohort, Contribution, Statistics


class CourseConflict(ValueError):
    pass


class StatisticsStore:
    def __init__(self, database_path: Path, secret: str, min_contributors: int):
        self.database_path = database_path
        self.secret = secret.encode("utf-8")
        self.min_contributors = min_contributors
        database_path.parent.mkdir(parents=True, exist_ok=True)
        # SQLite otherwise creates the file using the process umask. Protect newly created contributions.
        try:
            descriptor = os.open(database_path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except FileExistsError:
            pass
        else:
            os.close(descriptor)
        with self.connection() as connection:
            connection.execute("PRAGMA journal_mode=WAL")
            legacy = connection.execute("SELECT sql FROM sqlite_master WHERE name='cohorts'").fetchone()
            if legacy is not None and "CHECK(stage = 'INTERNAL_60')" in legacy["sql"]:
                self._migrate_internal_only(connection)
            connection.executescript("""
                CREATE TABLE IF NOT EXISTS cohorts (
                    cohort_key TEXT PRIMARY KEY,
                    campus TEXT NOT NULL,
                    semester_id TEXT NOT NULL,
                    class_id TEXT NOT NULL,
                    stage TEXT NOT NULL,
                    marks_basis INTEGER NOT NULL,
                    course_code TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    CHECK((stage='INTERNAL_60' AND marks_basis=60) OR (stage='FINAL_100' AND marks_basis=100))
                );
                CREATE TABLE IF NOT EXISTS contributions (
                    cohort_key TEXT NOT NULL REFERENCES cohorts(cohort_key),
                    participant_hash TEXT NOT NULL,
                    total REAL NOT NULL CHECK(total >= 0 AND total <= 100),
                    updated_at TEXT NOT NULL,
                    PRIMARY KEY(cohort_key, participant_hash)
                );
            """)
            columns = {row["name"] for row in connection.execute("PRAGMA table_info(contributions)")}
            if "academic_participant_hash" not in columns:
                connection.execute("ALTER TABLE contributions ADD COLUMN academic_participant_hash TEXT")
            connection.executescript("""
                CREATE INDEX IF NOT EXISTS contributions_academic_participant
                    ON contributions(academic_participant_hash, cohort_key);
                CREATE TABLE IF NOT EXISTS academic_summaries (
                    participant_hash TEXT PRIMARY KEY,
                    cgpa_at_least_nine INTEGER NOT NULL CHECK(cgpa_at_least_nine IN (0,1)),
                    share_class_tally INTEGER NOT NULL DEFAULT 0 CHECK(share_class_tally IN (0,1)),
                    updated_at TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS academic_summary_state (
                    singleton INTEGER PRIMARY KEY CHECK(singleton=1), updated_at TEXT NOT NULL
                );
                INSERT OR IGNORE INTO academic_summary_state VALUES
                    (1, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'));
            """)

    @staticmethod
    def _migrate_internal_only(connection: sqlite3.Connection) -> None:
        """Preserve existing /60 rows and participant hashes while adding the final /100 stage."""
        connection.execute("PRAGMA foreign_keys=OFF")
        try:
            connection.executescript("""
                BEGIN IMMEDIATE;
                CREATE TABLE cohorts_new (
                    cohort_key TEXT PRIMARY KEY, campus TEXT NOT NULL, semester_id TEXT NOT NULL,
                    class_id TEXT NOT NULL, stage TEXT NOT NULL, marks_basis INTEGER NOT NULL,
                    course_code TEXT NOT NULL, updated_at TEXT NOT NULL,
                    CHECK((stage='INTERNAL_60' AND marks_basis=60) OR (stage='FINAL_100' AND marks_basis=100))
                );
                CREATE TABLE contributions_new (
                    cohort_key TEXT NOT NULL REFERENCES cohorts_new(cohort_key),
                    participant_hash TEXT NOT NULL, total REAL NOT NULL CHECK(total >= 0 AND total <= 100),
                    updated_at TEXT NOT NULL, PRIMARY KEY(cohort_key, participant_hash)
                );
                INSERT INTO cohorts_new SELECT * FROM cohorts;
                INSERT INTO contributions_new SELECT * FROM contributions;
                DROP TABLE contributions;
                DROP TABLE cohorts;
                ALTER TABLE cohorts_new RENAME TO cohorts;
                ALTER TABLE contributions_new RENAME TO contributions;
                PRAGMA user_version=2;
                COMMIT;
            """)
        except Exception:
            if connection.in_transaction:
                connection.execute("ROLLBACK")
            raise
        finally:
            connection.execute("PRAGMA foreign_keys=ON")

    @contextmanager
    def connection(self):
        connection = sqlite3.connect(self.database_path, timeout=10, isolation_level=None)
        connection.row_factory = sqlite3.Row
        connection.execute("PRAGMA foreign_keys=ON")
        connection.execute("PRAGMA busy_timeout=10000")
        try:
            yield connection
        finally:
            connection.close()

    @staticmethod
    def cohort_key(cohort: Cohort) -> str:
        return json.dumps([cohort.campus, cohort.semesterId, cohort.classId, cohort.stage, cohort.marksBasis],
                          separators=(",", ":"))

    def participant_hash(self, identity: str, cohort_key: str) -> str:
        # Each cohort uses a different pseudonym; the raw Firebase UID or local UUID is never stored.
        payload = json.dumps(["studentcc-statistics-v1", cohort_key, identity], separators=(",", ":"))
        return hmac.new(self.secret, payload.encode("utf-8"), hashlib.sha256).hexdigest()

    def academic_hash(self, identity: str) -> str:
        payload = json.dumps(["studentcc-academic-summary-v1", identity], separators=(",", ":"))
        return hmac.new(self.secret, payload.encode("utf-8"), hashlib.sha256).hexdigest()

    def contribute(self, contribution: Contribution, identity: str) -> Statistics:
        key = self.cohort_key(contribution)
        now = self.now()
        with self.connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            try:
                existing = connection.execute("SELECT course_code FROM cohorts WHERE cohort_key=?", (key,)).fetchone()
                if existing is not None and existing["course_code"] != contribution.courseCode.upper():
                    raise CourseConflict("This VTOP class is already associated with a different course code")
                participant_hash = self.participant_hash(identity, key)
                previous = connection.execute(
                    "SELECT total, academic_participant_hash FROM contributions WHERE cohort_key=? AND participant_hash=?",
                    (key, participant_hash)).fetchone()
                academic_hash = self.academic_hash(identity)
                if previous is not None and previous["total"] == contribution.total and previous["academic_participant_hash"] == academic_hash:
                    result = self._statistics(connection, contribution, key)
                    connection.execute("COMMIT")
                    return result
                connection.execute("""INSERT INTO cohorts VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(cohort_key) DO UPDATE SET updated_at=excluded.updated_at""",
                    (key, contribution.campus, contribution.semesterId, contribution.classId,
                     contribution.stage, contribution.marksBasis, contribution.courseCode.upper(), now))
                connection.execute("""INSERT INTO contributions
                    (cohort_key, participant_hash, total, updated_at, academic_participant_hash) VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT(cohort_key, participant_hash)
                    DO UPDATE SET total=excluded.total, updated_at=excluded.updated_at,
                        academic_participant_hash=excluded.academic_participant_hash""",
                    (key, participant_hash, contribution.total, now, academic_hash))
                result = self._statistics(connection, contribution, key)
                connection.execute("COMMIT")
                return result
            except Exception:
                connection.execute("ROLLBACK")
                raise

    def statistics(self, cohort: Cohort) -> Statistics:
        with self.connection() as connection:
            connection.execute("BEGIN")
            try:
                result = self._statistics(connection, cohort, self.cohort_key(cohort))
                connection.execute("COMMIT")
                return result
            except Exception:
                connection.execute("ROLLBACK")
                raise

    def _statistics(self, connection: sqlite3.Connection, cohort: Cohort, key: str) -> Statistics:
        row = connection.execute("SELECT updated_at FROM cohorts WHERE cohort_key=?", (key,)).fetchone()
        totals = [item["total"] for item in connection.execute(
            "SELECT total FROM contributions WHERE cohort_key=?", (key,))]
        count = len(totals)
        tally = connection.execute("""SELECT COUNT(DISTINCT summary.participant_hash) AS count
            FROM academic_summaries summary
            JOIN contributions member ON member.academic_participant_hash=summary.participant_hash
            JOIN cohorts class ON class.cohort_key=member.cohort_key
            WHERE class.campus=? AND class.semester_id=? AND class.class_id=?
                AND summary.share_class_tally=1 AND summary.cgpa_at_least_nine=1""",
            (cohort.campus, cohort.semesterId, cohort.classId)).fetchone()["count"]
        result = Statistics(campus=cohort.campus, semesterId=cohort.semesterId, classId=cohort.classId,
                            stage=cohort.stage, marksBasis=cohort.marksBasis, count=count,
                            minContributors=self.min_contributors,
                            status="available" if count >= self.min_contributors else "insufficient_data",
                            updatedAt=row["updated_at"] if row is not None else None,
                            cgpaAtLeastNineCount=tally)
        if count >= self.min_contributors:
            result.mean = math.fsum(totals) / count
            result.variance = math.fsum((total - result.mean) ** 2 for total in totals) / count
            result.sd = math.sqrt(result.variance)
        return result

    def save_academic_summary(self, summary: AcademicSummary, identity: str) -> None:
        participant_hash, now = self.academic_hash(identity), self.now()
        with self.connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            try:
                previous = connection.execute("SELECT * FROM academic_summaries WHERE participant_hash=?",
                                              (participant_hash,)).fetchone()
                changed = previous is None or previous["cgpa_at_least_nine"] != summary.cgpaAtLeastNine or previous["share_class_tally"] != summary.shareClassTally
                if changed:
                    connection.execute("""INSERT INTO academic_summaries VALUES (?, ?, ?, ?)
                        ON CONFLICT(participant_hash) DO UPDATE SET cgpa_at_least_nine=excluded.cgpa_at_least_nine,
                            share_class_tally=excluded.share_class_tally, updated_at=excluded.updated_at""",
                        (participant_hash, int(summary.cgpaAtLeastNine), int(summary.shareClassTally), now))
                    connection.execute("UPDATE academic_summary_state SET updated_at=? WHERE singleton=1", (now,))
                if summary.shareClassTally:
                    # Explicit new consent can link previously accepted totals from this identity.
                    for row in connection.execute("SELECT cohort_key FROM cohorts").fetchall():
                        key = row["cohort_key"]
                        connection.execute("""UPDATE contributions SET academic_participant_hash=?
                            WHERE cohort_key=? AND participant_hash=?""",
                            (participant_hash, key, self.participant_hash(identity, key)))
                connection.execute("COMMIT")
            except Exception:
                connection.execute("ROLLBACK")
                raise

    def academic_statistics(self) -> dict:
        with self.connection() as connection:
            row = connection.execute("""SELECT (SELECT COUNT(*) FROM academic_summaries
                WHERE cgpa_at_least_nine=1) AS count, updated_at FROM academic_summary_state WHERE singleton=1""").fetchone()
            return {"source": "studentcc", "cgpaAtLeastNineCount": row["count"], "updatedAt": row["updated_at"]}

    def withdraw(self, identity: str) -> tuple[int, int]:
        """Erase every contribution for this participant without a cross-cohort identity table."""
        deleted = 0
        now = self.now()
        with self.connection() as connection:
            connection.execute("BEGIN IMMEDIATE")
            try:
                for row in connection.execute("SELECT cohort_key FROM cohorts").fetchall():
                    key = row["cohort_key"]
                    cursor = connection.execute(
                        "DELETE FROM contributions WHERE cohort_key=? AND participant_hash=?",
                        (key, self.participant_hash(identity, key)))
                    if cursor.rowcount:
                        deleted += cursor.rowcount
                        connection.execute("UPDATE cohorts SET updated_at=? WHERE cohort_key=?", (now, key))
                academic_deleted = connection.execute("DELETE FROM academic_summaries WHERE participant_hash=?",
                    (self.academic_hash(identity),)).rowcount
                if academic_deleted:
                    connection.execute("UPDATE academic_summary_state SET updated_at=? WHERE singleton=1", (now,))
                connection.execute("COMMIT")
                return deleted, academic_deleted
            except Exception:
                connection.execute("ROLLBACK")
                raise

    @staticmethod
    def now() -> str:
        return datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
