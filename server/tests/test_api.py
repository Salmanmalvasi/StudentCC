from concurrent.futures import ThreadPoolExecutor
from dataclasses import replace
import json
import math
import stat
import sqlite3
import statistics
from uuid import uuid4

from fastapi.testclient import TestClient
import pytest

from studentcc_statistics.app import create_app
from studentcc_statistics.config import Settings
from studentcc_statistics.store import StatisticsStore


COHORT = {"campus": "CH", "semesterId": "CH20262601", "classId": "SYNTHETIC_CLASS_1",
          "stage": "INTERNAL_60", "marksBasis": 60}


@pytest.fixture
def settings(tmp_path):
    return Settings(database_path=tmp_path / "statistics.sqlite3", participant_secret="s" * 64,
                    auth_mode="development")


@pytest.fixture
def app(settings):
    return create_app(settings)


@pytest.fixture
def client(app):
    with TestClient(app, client=("127.0.0.1", 50000)) as client:
        yield client


def auth(identity=None):
    return {"X-StudentCC-Participant": str(uuid4()) if identity is None else identity}


def contribution(total=42.5, **scope):
    return {**COHORT, "courseCode": "BCSE101L", "total": total, **scope}


def submit(client, total=42.5, participant=None, **scope):
    return client.post("/v1/contributions", headers=auth(participant), json=contribution(total, **scope))


def fetch(client, **scope):
    return client.get("/v1/class-statistics", params={**COHORT, **scope})


def test_unknown_class_returns_metadata_and_hides_aggregates(client):
    response = fetch(client)
    assert response.status_code == 200
    payload = response.json()
    assert payload == {**COHORT, "source": "studentcc", "count": 0, "minContributors": 1,
                       "status": "insufficient_data", "updatedAt": None, "cgpaAtLeastNineCount": 0}


def test_fractional_totals_preserved_without_ceiling_and_population_variance(client):
    totals = [40.1, 42.35, 43.7, 50.8, 54.55]
    for total in totals:
        assert submit(client, total).status_code == 200
    payload = fetch(client).json()
    assert payload["status"] == "available"
    assert payload["count"] == 5
    assert payload["mean"] == pytest.approx(statistics.mean(totals))
    assert payload["variance"] == pytest.approx(statistics.pvariance(totals))
    assert payload["sd"] == pytest.approx(statistics.pstdev(totals))
    assert payload["mean"] != statistics.mean([math.ceil(value) for value in totals])
    assert payload["updatedAt"].endswith("Z")


def test_first_contributor_statistics_are_visible_without_a_five_sample_gate(client):
    assert {"mean", "variance", "sd"}.isdisjoint(fetch(client).json())
    response = submit(client, 42.35)
    assert response.status_code == 200
    assert response.json()["status"] == "available"
    assert response.json()["count"] == 1
    assert response.json()["minContributors"] == 1
    assert response.json()["mean"] == 42.35
    assert response.json()["variance"] == 0
    assert response.json()["sd"] == 0
    assert fetch(client).json()["mean"] == 42.35
    for _ in range(3):
        assert submit(client).json()["status"] == "available"


def test_participant_update_replaces_prior_value_without_count_increase(client):
    participant = str(uuid4())
    for value in [20, 30, 40, 50]:
        submit(client, value)
    submit(client, 35.1, participant)
    response = submit(client, 45.3, participant)
    assert response.status_code == 200
    assert response.json()["count"] == 5
    assert response.json()["mean"] == pytest.approx((20 + 30 + 40 + 50 + 45.3) / 5)
    assert response.json()["variance"] == pytest.approx(statistics.pvariance([20, 30, 40, 50, 45.3]))


def test_identical_retry_does_not_change_count_or_updated_timestamp(client, monkeypatch):
    participant = str(uuid4())
    monkeypatch.setattr(StatisticsStore, "now", staticmethod(lambda: "2026-11-13T12:00:00.000Z"))
    original = submit(client, 41.25, participant).json()
    monkeypatch.setattr(StatisticsStore, "now", staticmethod(lambda: "2026-11-13T13:00:00.000Z"))
    assert submit(client, 41.25, participant).json() == original
    changed = submit(client, 41.3, participant).json()
    assert changed["updatedAt"] == "2026-11-13T13:00:00.000Z"
    assert changed["count"] == 1


def test_concurrent_distinct_contributors_are_not_lost(client):
    totals = [10 + index * 0.25 for index in range(30)]
    with ThreadPoolExecutor(max_workers=12) as executor:
        statuses = list(executor.map(lambda total: submit(client, total).status_code, totals))
    assert statuses == [200] * 30
    payload = fetch(client).json()
    assert payload["count"] == 30
    assert payload["mean"] == pytest.approx(statistics.mean(totals))
    assert payload["variance"] == pytest.approx(statistics.pvariance(totals))


def test_concurrent_retries_of_same_participant_are_one_row(client, app):
    participant = str(uuid4())
    totals = [30 + index * 0.1 for index in range(20)]
    with ThreadPoolExecutor(max_workers=10) as executor:
        statuses = list(executor.map(lambda total: submit(client, total, participant).status_code, totals))
    assert statuses == [200] * len(totals)
    assert fetch(client).json()["count"] == 1
    with app.state.store.connection() as connection:
        values = [row["total"] for row in connection.execute("SELECT total FROM contributions")]
    assert len(values) == 1
    assert values[0] in totals


def test_cohort_separates_class_semester_and_campus(client):
    participant = str(uuid4())
    scopes = [{}, {"semesterId": "CH20262602"}, {"classId": "SYNTHETIC_CLASS_2"}, {"campus": "VL"}]
    for scope in scopes:
        assert submit(client, 42, participant, **scope).json()["count"] == 1
    for scope in scopes:
        assert fetch(client, **scope).json()["count"] == 1
    assert fetch(client, classId="SYNTHETIC_CLASS_3").json()["count"] == 0
    assert fetch(client, stage="FINAL_100", marksBasis=100).json()["count"] == 0


def test_withdrawal_erases_all_current_participant_cohorts_and_retains_others(client):
    participant = str(uuid4())
    submit(client, 40, participant)
    submit(client, 40, participant, classId="SYNTHETIC_CLASS_2")
    submit(client, 40, participant, semesterId="CH20262602")
    for _ in range(4):
        submit(client, 45)
    assert fetch(client).json()["status"] == "available"
    response = client.delete("/v1/contributions", headers=auth(participant))
    assert response.json() == {"source": "studentcc", "status": "withdrawn", "deletedContributions": 3,
                              "deletedAcademicSummaries": 0}
    remaining = fetch(client).json()
    assert remaining["count"] == 4
    assert remaining["status"] == "available"
    assert remaining["mean"] == 45
    emptied = fetch(client, classId="SYNTHETIC_CLASS_2").json()
    assert emptied["count"] == 0
    assert emptied["status"] == "insufficient_data"
    assert {"mean", "variance", "sd"}.isdisjoint(emptied)
    assert client.delete("/v1/contributions", headers=auth(participant)).json()["deletedContributions"] == 0


def test_raw_identity_is_never_persisted_and_pseudonym_differs_per_cohort(client, app):
    participant = str(uuid4())
    submit(client, 42, participant)
    submit(client, 42, participant, classId="SYNTHETIC_CLASS_2")
    with app.state.store.connection() as connection:
        rows = connection.execute("SELECT * FROM contributions").fetchall()
        dump = "\n".join(connection.iterdump())
    assert participant not in dump
    assert "development:" not in dump
    assert len({row["participant_hash"] for row in rows}) == 2
    assert all(len(row["participant_hash"]) == 64 for row in rows)
    assert "password" not in dump.lower()
    assert "vtop_session" not in dump.lower()


def test_database_restart_keeps_contributor_identity_and_previous_value(client, settings):
    participant = str(uuid4())
    submit(client, 42, participant)
    restarted = create_app(settings)
    with TestClient(restarted, client=("127.0.0.1", 50001)) as second:
        assert submit(second, 43, participant).json()["count"] == 1


def test_conflicting_course_code_rejected_without_mutating_existing_cohort(client):
    submit(client, 40)
    assert submit(client, 42, courseCode="OTHER101").status_code == 409
    assert fetch(client).json()["count"] == 1
    assert submit(client, 42, courseCode="bcse101l").status_code == 200


@pytest.mark.parametrize("bad_total", [-0.01, 60.01, "42.5", True, None, float("nan"), float("inf")])
def test_invalid_totals_are_rejected_without_echoing_input(client, bad_total):
    response = client.post("/v1/contributions", headers={**auth(), "Content-Type": "application/json"},
                           content=json.dumps(contribution(bad_total)))
    assert response.status_code == 422
    assert response.json() == {"detail": "Invalid contribution or cohort parameters"}
    assert fetch(client).json()["count"] == 0


@pytest.mark.parametrize("scope", [{"marksBasis": 100}, {"stage": "FINAL_100"}, {"campus": "unknown"},
                                   {"classId": ""}, {"semesterId": "x" * 81}, {"courseCode": ""}])
def test_invalid_cohort_and_course_parameters_are_rejected(client, scope):
    assert submit(client, **scope).status_code == 422


def test_unknown_body_fields_and_credentials_are_rejected_without_echo(client):
    body = {**contribution(), "password": "DO_NOT_ECHO", "studentId": "24BCE9999"}
    response = client.post("/v1/contributions", headers=auth(), json=body)
    assert response.status_code == 422
    assert "DO_NOT_ECHO" not in response.text
    assert "24BCE9999" not in response.text
    assert fetch(client, unexpected="field").status_code == 422


def test_write_and_withdrawal_require_authenticated_participant(client):
    assert client.post("/v1/contributions", json=contribution()).status_code == 401
    assert client.delete("/v1/contributions").status_code == 401
    for bad in ["24BCE9999", "not-a-uuid", "", "00000000-0000-0000-0000-000000000000"]:
        assert submit(client, participant=bad).status_code == 401


def test_development_mode_refuses_external_binding_and_clients_even_with_spoofed_headers(settings):
    with pytest.raises(ValueError, match="loopback"):
        create_app(replace(settings, bind_host="0.0.0.0"))
    with TestClient(create_app(settings), client=("192.0.2.10", 50000)) as remote:
        headers = {**auth(), "X-Forwarded-For": "127.0.0.1"}
        assert remote.post("/v1/contributions", headers=headers, json=contribution()).status_code == 403
        assert remote.get("/health", headers=headers).status_code == 403


def test_default_mode_refuses_unsigned_launch_without_production_credentials(monkeypatch):
    for key in ["STUDENTCC_STATS_AUTH_MODE", "STUDENTCC_STATS_PARTICIPANT_SECRET", "STUDENTCC_STATS_FIREBASE_PROJECT_ID"]:
        monkeypatch.delenv(key, raising=False)
    with pytest.raises(ValueError):
        Settings.from_environment()


def test_production_requires_verified_bearer_and_alias_and_rejects_unsigned_header(settings):
    production = replace(settings, auth_mode="production", firebase_project_id="studentcc-test")

    def verify(token):
        if token != "valid-test-token":
            raise ValueError("Invalid token")
        return "firebase-test-participant"

    with TestClient(create_app(production, token_verifier=verify), client=("192.0.2.10", 50000)) as client:
        assert client.post("/v1/contributions", headers=auth(), json=contribution()).status_code == 401
        assert client.post("/v1/contributions", headers={"Authorization": "Bearer forged"}, json=contribution()).status_code == 401
        token = {"Authorization": "Bearer valid-test-token"}
        assert client.post("/v1/contributions", headers=token, json=contribution()).status_code == 401
        alias = auth()
        assert client.post("/v1/contributions", headers={**alias, "Authorization": "Bearer forged"}, json=contribution()).status_code == 401
        response = client.post("/v1/contributions", headers={**token, **alias}, json=contribution())
        assert response.status_code == 200
        assert client.delete("/v1/contributions", headers={**token, **alias}).json()["deletedContributions"] == 1


def test_two_account_aliases_under_same_verified_install_uid_have_independent_withdrawal(settings):
    production = replace(settings, auth_mode="production", firebase_project_id="studentcc-test")
    app = create_app(production, token_verifier=lambda token: "shared-install-firebase-uid")
    first = {"Authorization": "Bearer test", **auth()}
    second = {"Authorization": "Bearer test", **auth()}
    with TestClient(app, client=("192.0.2.10", 50000)) as client:
        assert client.post("/v1/contributions", headers=first, json=contribution(40)).json()["count"] == 1
        assert client.post("/v1/contributions", headers=second, json=contribution(45)).json()["count"] == 2
        assert client.post("/v1/contributions", headers=first, json=contribution(41)).json()["count"] == 2
        assert client.delete("/v1/contributions", headers=first).json()["deletedContributions"] == 1
        assert fetch(client).json()["count"] == 1
        assert client.delete("/v1/contributions", headers=first).json()["deletedContributions"] == 0
        assert client.delete("/v1/contributions", headers=second).json()["deletedContributions"] == 1
    with app.state.store.connection() as connection:
        assert "shared-install-firebase-uid" not in "\n".join(connection.iterdump())


def test_production_without_project_or_with_invalid_verified_identity_is_rejected(settings):
    with pytest.raises(ValueError, match="Firebase"):
        create_app(replace(settings, auth_mode="production"), token_verifier=lambda token: "uid")
    production = replace(settings, auth_mode="production", firebase_project_id="studentcc-test")
    with TestClient(create_app(production, token_verifier=lambda token: None), client=("192.0.2.10", 50000)) as client:
        assert client.post("/v1/contributions", headers={"Authorization": "Bearer test"}, json=contribution()).status_code == 401


@pytest.mark.parametrize("minimum", [-1, 0, 2, 5, 101])
def test_minimum_is_pinned_to_one_without_configurable_sample_gate(settings, minimum):
    with pytest.raises(ValueError, match="one"):
        create_app(replace(settings, min_contributors=minimum))


def test_legacy_environment_sample_gate_does_not_restrict_first_contributor(tmp_path, monkeypatch):
    monkeypatch.setenv("STUDENTCC_STATS_MIN_CONTRIBUTORS", "5")
    settings = Settings.from_environment(database_path=str(tmp_path / "local.sqlite3"), auth_mode="development")
    assert settings.min_contributors == 1


def test_new_database_and_development_secret_are_owner_readable_only(tmp_path, monkeypatch):
    monkeypatch.delenv("STUDENTCC_STATS_PARTICIPANT_SECRET", raising=False)
    configured = Settings.from_environment(database_path=str(tmp_path / "local.sqlite3"), auth_mode="development")
    create_app(configured)
    assert stat.S_IMODE(configured.database_path.stat().st_mode) == 0o600
    assert stat.S_IMODE(configured.database_path.with_suffix(".secret").stat().st_mode) == 0o600
    restarted = Settings.from_environment(database_path=str(tmp_path / "local.sqlite3"), auth_mode="development")
    assert restarted.participant_secret == configured.participant_secret


def test_database_operational_errors_do_not_expose_database_details(client, monkeypatch):
    def unavailable(self, cohort):
        raise sqlite3.OperationalError("DO_NOT_ECHO_DATABASE_PATH")
    monkeypatch.setattr(StatisticsStore, "statistics", unavailable)
    response = fetch(client)
    assert response.status_code == 503
    assert "DO_NOT_ECHO" not in response.text


def test_internal_and_final_totals_are_separate_and_final_updates_replace_rows(client):
    participant = str(uuid4())
    final_scope = {"stage": "FINAL_100", "marksBasis": 100}
    assert submit(client, 42.35, participant).status_code == 200
    first = submit(client, 82.75, participant, **final_scope)
    assert first.status_code == 200
    assert first.json()["mean"] == 82.75
    assert first.json()["sd"] == 0
    assert first.json()["marksBasis"] == 100
    updated = submit(client, 87.2, participant, **final_scope).json()
    assert updated["count"] == 1
    assert updated["mean"] == 87.2
    assert fetch(client).json()["mean"] == 42.35
    assert fetch(client, **final_scope).json()["mean"] == 87.2
    assert client.delete("/v1/contributions", headers=auth(participant)).json()["deletedContributions"] == 2
    assert fetch(client).json()["count"] == 0
    assert fetch(client, **final_scope).json()["count"] == 0


@pytest.mark.parametrize("total", [0, 60.01, 99.99, 100])
def test_final_total_boundaries_are_accepted_without_rounding(client, total):
    response = submit(client, total, stage="FINAL_100", marksBasis=100)
    assert response.status_code == 200
    assert response.json()["mean"] == total
    assert response.json()["count"] == 1


@pytest.mark.parametrize("total", [-0.01, 100.01, "82.5", True])
def test_invalid_final_total_is_rejected(client, total):
    assert submit(client, total, stage="FINAL_100", marksBasis=100).status_code == 422
    assert fetch(client, stage="FINAL_100", marksBasis=100).json()["count"] == 0


def test_legacy_internal_database_migrates_without_losing_rows_or_identity(settings):
    # Match the original /60-only schema so an installed local server keeps existing contributions.
    from studentcc_statistics.models import Cohort
    cohort = Cohort(**COHORT)
    participant = str(uuid4())
    key = StatisticsStore.cohort_key(cohort)
    identity = "development:" + participant
    import hashlib
    import hmac
    pseudonym = hmac.new(settings.participant_secret.encode(),
                         json.dumps(["studentcc-statistics-v1", key, identity], separators=(",", ":")).encode(),
                         hashlib.sha256).hexdigest()
    connection = sqlite3.connect(settings.database_path)
    connection.executescript("""
        CREATE TABLE cohorts (
            cohort_key TEXT PRIMARY KEY, campus TEXT NOT NULL, semester_id TEXT NOT NULL,
            class_id TEXT NOT NULL, stage TEXT NOT NULL CHECK(stage = 'INTERNAL_60'),
            marks_basis INTEGER NOT NULL CHECK(marks_basis = 60), course_code TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );
        CREATE TABLE contributions (
            cohort_key TEXT NOT NULL REFERENCES cohorts(cohort_key), participant_hash TEXT NOT NULL,
            total REAL NOT NULL CHECK(total >= 0 AND total <= 60), updated_at TEXT NOT NULL,
            PRIMARY KEY(cohort_key, participant_hash)
        );
    """)
    timestamp = "2026-11-13T12:00:00.000Z"
    connection.execute("INSERT INTO cohorts VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                       (key, "CH", COHORT["semesterId"], COHORT["classId"], "INTERNAL_60", 60, "BCSE101L", timestamp))
    connection.execute("INSERT INTO contributions VALUES (?, ?, ?, ?)", (key, pseudonym, 42.35, timestamp))
    connection.commit()
    connection.close()
    upgraded = create_app(settings)
    with TestClient(upgraded, client=("127.0.0.1", 50000)) as client:
        assert fetch(client).json()["mean"] == 42.35
        assert fetch(client).json()["updatedAt"] == timestamp
        assert submit(client, 45.75, participant).json()["count"] == 1
        assert submit(client, 82.75, participant, stage="FINAL_100", marksBasis=100).status_code == 200
    with upgraded.state.store.connection() as connection:
        assert list(connection.execute("PRAGMA foreign_key_check")) == []
        assert connection.execute("PRAGMA user_version").fetchone()[0] == 2
    restarted = create_app(settings)
    with TestClient(restarted, client=("127.0.0.1", 50000)) as client:
        assert fetch(client).json()["mean"] == 45.75
        assert fetch(client, stage="FINAL_100", marksBasis=100).json()["mean"] == 82.75
        assert client.delete("/v1/contributions", headers=auth(participant)).json()["deletedContributions"] == 2
