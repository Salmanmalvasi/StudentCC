from dataclasses import replace
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from studentcc_statistics.app import create_app
from studentcc_statistics.config import Settings
from studentcc_statistics.store import StatisticsStore


SCOPE = {"campus": "CH", "semesterId": "TEST_SEM", "classId": "TEST_CLASS",
         "stage": "INTERNAL_60", "marksBasis": 60}
FINAL = {**SCOPE, "stage": "FINAL_100", "marksBasis": 100}
OWNER_TOKEN = "synthetic-owner-token-for-testing-only"


@pytest.fixture
def app(tmp_path):
    return create_app(Settings(tmp_path / "tally.sqlite3", "synthetic-participant-secret-for-testing",
                               auth_mode="development", admin_stats_token=OWNER_TOKEN))


@pytest.fixture
def client(app):
    with TestClient(app, client=("127.0.0.1", 50000)) as client:
        yield client


def alias():
    return {"X-StudentCC-Participant": str(uuid4())}


def summary(client, headers, flag=True, public=True):
    return client.post("/v1/academic-summary", headers=headers,
                       json={"cgpaAtLeastNine": flag, "shareClassTally": public})


def contribute(client, headers, scope=SCOPE):
    return client.post("/v1/contributions", headers=headers,
                       json={**scope, "courseCode": "TEST101L", "total": 42.35})


def stats(client, scope=SCOPE):
    return client.get("/v1/class-statistics", params=scope).json()


def owner(client):
    return client.get("/v1/admin/academic-summary", headers={"Authorization": "Bearer " + OWNER_TOKEN}).json()


def test_private_and_public_consent_remain_distinct(client):
    headers = alias()
    assert client.post("/v1/academic-summary", headers=headers, json={"cgpaAtLeastNine": True}).status_code == 200
    assert contribute(client, headers).status_code == 200
    assert stats(client)["cgpaAtLeastNineCount"] == 0
    assert owner(client)["cgpaAtLeastNineCount"] == 1
    assert summary(client, headers).status_code == 200
    assert stats(client)["cgpaAtLeastNineCount"] == 1
    assert summary(client, headers, public=False).status_code == 200
    assert stats(client)["cgpaAtLeastNineCount"] == 0
    assert owner(client)["cgpaAtLeastNineCount"] == 1


def test_class_count_requires_membership_and_deduplicates_assessment_stages(client):
    both, final_only = alias(), alias()
    summary(client, both)
    assert stats(client)["cgpaAtLeastNineCount"] == 0
    contribute(client, both)
    contribute(client, both, FINAL)
    summary(client, final_only)
    contribute(client, final_only, FINAL)
    assert stats(client)["count"] == 1
    assert stats(client)["cgpaAtLeastNineCount"] == 2
    assert stats(client, FINAL)["count"] == 2
    assert stats(client, FINAL)["cgpaAtLeastNineCount"] == 2


def test_threshold_update_and_withdrawal_change_counts_atomically(client, app, monkeypatch):
    first, other = alias(), alias()
    for headers in (first, other):
        contribute(client, headers)
        summary(client, headers)
    sentinel = "2001-01-01T00:00:00.000Z"
    with app.state.store.connection() as connection:
        connection.execute("UPDATE academic_summary_state SET updated_at=?", (sentinel,))
    summary(client, first)
    assert owner(client)["updatedAt"] == sentinel
    monkeypatch.setattr(StatisticsStore, "now", staticmethod(lambda: "2026-11-13T12:00:00.000Z"))
    summary(client, first, flag=False)
    assert stats(client)["cgpaAtLeastNineCount"] == 1
    removed = client.delete("/v1/contributions", headers=other).json()
    assert removed["deletedContributions"] == 1
    assert removed["deletedAcademicSummaries"] == 1
    assert stats(client)["cgpaAtLeastNineCount"] == 0
    assert owner(client)["cgpaAtLeastNineCount"] == 0
    assert client.delete("/v1/contributions", headers=other).json()["deletedAcademicSummaries"] == 0


def test_class_tally_isolates_campus_semester_and_class(client):
    headers = alias()
    contribute(client, headers)
    summary(client, headers)
    for scope in ({**SCOPE, "campus": "VL"}, {**SCOPE, "semesterId": "OTHER_SEM"},
                  {**SCOPE, "classId": "OTHER_CLASS"}):
        assert stats(client, scope)["cgpaAtLeastNineCount"] == 0
        other = alias()
        contribute(client, other, scope)
        summary(client, other)
        assert stats(client, scope)["cgpaAtLeastNineCount"] == 1
        assert stats(client)["cgpaAtLeastNineCount"] == 1


@pytest.mark.parametrize("body", [{}, {"cgpaAtLeastNine": 1}, {"cgpaAtLeastNine": "true"},
    {"cgpaAtLeastNine": True, "shareClassTally": 1}, {"cgpaAtLeastNine": True, "shareClassTally": None},
    {"cgpaAtLeastNine": True, "cgpa": 9.87}, {"cgpaAtLeastNine": True, "classId": "OTHER_CLASS"}])
def test_academic_payload_accepts_only_disclosed_booleans(client, body):
    response = client.post("/v1/academic-summary", headers=alias(), json=body)
    assert response.status_code == 422
    assert "9.87" not in response.text
    assert owner(client)["cgpaAtLeastNineCount"] == 0


def test_owner_endpoint_and_summary_require_their_own_authentication(client, app):
    assert client.post("/v1/academic-summary", json={"cgpaAtLeastNine": True}).status_code == 401
    assert client.get("/v1/admin/academic-summary").status_code == 401
    assert client.get("/v1/admin/academic-summary", headers=alias()).status_code == 401
    assert client.get("/v1/admin/academic-summary", headers={"Authorization": "Bearer wrong"}).status_code == 401
    unconfigured = create_app(replace(app.state.settings, admin_stats_token=None))
    with TestClient(unconfigured, client=("127.0.0.1", 50000)) as other:
        assert other.get("/v1/admin/academic-summary").status_code == 503


def test_nonempty_withdrawal_preserves_academic_and_course_data(client):
    headers = alias()
    contribute(client, headers)
    summary(client, headers)
    assert client.request("DELETE", "/v1/contributions", headers=headers, content="{}").status_code == 422
    assert client.delete("/v1/contributions?classId=OTHER", headers=headers).status_code == 422
    assert stats(client)["cgpaAtLeastNineCount"] == 1
    assert stats(client)["count"] == 1


def test_restart_preserves_threshold_consent_and_pseudonyms(client, app):
    headers = alias()
    contribute(client, headers)
    summary(client, headers)
    restarted = create_app(app.state.settings)
    with TestClient(restarted, client=("127.0.0.1", 50000)) as other:
        assert stats(other)["cgpaAtLeastNineCount"] == 1
        assert other.delete("/v1/contributions", headers=headers).json()["deletedAcademicSummaries"] == 1
    with app.state.store.connection() as connection:
        assert headers["X-StudentCC-Participant"] not in "\n".join(connection.iterdump())


def test_explicit_public_consent_links_only_that_identitys_legacy_rows(client, app):
    first, other = alias(), alias()
    contribute(client, first)
    contribute(client, other)
    with app.state.store.connection() as connection:
        connection.execute("UPDATE contributions SET academic_participant_hash=NULL")
    assert stats(client)["cgpaAtLeastNineCount"] == 0
    summary(client, first)
    assert stats(client)["cgpaAtLeastNineCount"] == 1
    with app.state.store.connection() as connection:
        assert connection.execute("SELECT COUNT(*) FROM contributions WHERE academic_participant_hash IS NULL").fetchone()[0] == 1
