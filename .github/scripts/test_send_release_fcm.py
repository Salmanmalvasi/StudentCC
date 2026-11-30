#!/usr/bin/env python3
"""Unit tests for .github/scripts/send_release_fcm.py."""

from __future__ import annotations

import base64
import contextlib
import http.server
import io
import json
import os
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
import send_release_fcm as mod  # noqa: E402


def _generate_test_rsa_pem() -> str:
    proc = subprocess.run(
        ["openssl", "genrsa", "2048"],
        capture_output=True,
        check=True,
    )
    return proc.stdout.decode("utf-8")


class SendReleaseFcmTest(unittest.TestCase):
    REPO = "Salmanmalvasi/StudentCC"
    TAG = "v1.7.0"
    SHA = "a" * 64

    def _sample_release(self, *, draft: bool = False, prerelease: bool = False, marker: bool = False) -> dict:
        assets = [
            {
                "name": "StudentCC.apk",
                "state": "uploaded",
                "size": 46000000,
                "digest": f"sha256:{self.SHA}",
                "browser_download_url": f"https://github.com/{self.REPO}/releases/download/{self.TAG}/StudentCC.apk",
            },
            {
                "name": "about.json",
                "state": "uploaded",
                "size": 512,
                "browser_download_url": f"https://github.com/{self.REPO}/releases/download/{self.TAG}/about.json",
            },
        ]
        if marker:
            assets.append({"name": mod.MARKER_ASSET_NAME, "state": "uploaded", "size": 120})
        return {
            "id": 999,
            "tag_name": self.TAG,
            "draft": draft,
            "prerelease": prerelease,
            "upload_url": "https://uploads.github.com/repos/Salmanmalvasi/StudentCC/releases/999/assets{?name,label}",
            "assets": assets,
        }

    def _sample_about(self, min_supported: int = 0) -> dict:
        return {
            "versionCode": 22,
            "versionName": "1.7.0",
            "tagName": self.TAG,
            "sha256": self.SHA,
            "minimumSupportedVersionCode": min_supported,
        }

    def test_validate_rejects_prerelease_and_draft(self) -> None:
        with self.assertRaises(ValueError):
            mod.validate_release_and_metadata(self._sample_release(prerelease=True), self._sample_about(), self.REPO, self.TAG)
        with self.assertRaises(ValueError):
            mod.validate_release_and_metadata(self._sample_release(draft=True), self._sample_about(), self.REPO, self.TAG)

    def test_validate_requires_apk_and_matching_sha(self) -> None:
        bad_about = self._sample_about()
        bad_about["sha256"] = "b" * 64
        with self.assertRaises(ValueError):
            mod.validate_release_and_metadata(self._sample_release(), bad_about, self.REPO, self.TAG)

        no_apk = self._sample_release()
        no_apk["assets"] = [a for a in no_apk["assets"] if a["name"] != "StudentCC.apk"]
        with self.assertRaises(ValueError):
            mod.validate_release_and_metadata(no_apk, self._sample_about(), self.REPO, self.TAG)

    def test_builds_dynamic_data_only_fcm_payload(self) -> None:
        metadata = mod.validate_release_and_metadata(self._sample_release(), self._sample_about(min_supported=22), self.REPO, self.TAG)
        payload = mod.build_fcm_payload(metadata, "update_notifications")
        message = payload["message"]

        self.assertEqual("update_notifications", message["topic"])
        self.assertNotIn("notification", message)
        self.assertEqual("high", message["android"]["priority"])
        data = message["data"]
        self.assertEqual("app_update", data["type"])
        self.assertEqual("open_app_update", data["action"])
        self.assertEqual("1.7.0", data["version_name"])
        self.assertEqual("22", data["version_code"])
        self.assertEqual("v1.7.0", data["tag_name"])
        self.assertEqual("22", data["minimum_supported_version_code"])
        self.assertEqual("true", data["mandatory"])
        self.assertIn("1.7.0", data["title"])
        self.assertIn("1.7.0", data["body"])
        self.assertNotIn("url", data)
        self.assertNotIn("action_url", data)

    def test_test_notification_refuses_production_topic_and_isolates_test_topic(self) -> None:
        pem = _generate_test_rsa_pem()
        sa = {
            "project_id": "studentcc-test",
            "client_email": "firebase-adminsdk@studentcc-test.iam.gserviceaccount.com",
            "private_key": pem,
        }
        secret_access_token = "ya29.test-only-token-never-expose"
        recorded_fcm: list[dict] = []

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:
                return

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(length).decode("utf-8")
                if self.path == "/oauth/token":
                    resp = json.dumps({"access_token": secret_access_token, "token_type": "Bearer"}).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(resp)
                    return
                if self.path == "/v1/projects/studentcc-test/messages:send":
                    recorded_fcm.append(json.loads(raw))
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(json.dumps({"name": "projects/studentcc-test/messages/test-1"}).encode("utf-8"))
                    return
                self.send_response(404)
                self.end_headers()

        gradle_fd, gradle_path = tempfile.mkstemp(prefix="build-", suffix=".gradle")
        with os.fdopen(gradle_fd, "w", encoding="utf-8") as handle:
            handle.write('defaultConfig {\n  versionCode 22\n  versionName "1.7.0"\n}\n')

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        base_url = f"http://127.0.0.1:{server.server_port}"
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        old_sa = os.environ.get("FIREBASE_SERVICE_ACCOUNT_JSON")
        try:
            os.environ["FIREBASE_SERVICE_ACCOUNT_JSON"] = json.dumps(sa)

            # Must refuse production topic in test mode
            err_buf = io.StringIO()
            with contextlib.redirect_stderr(err_buf):
                blocked_code = mod.main([
                    "--test-notification",
                    "--topic",
                    "update_notifications",
                    "--gradle-file",
                    gradle_path,
                    "--oauth-token-url",
                    f"{base_url}/oauth/token",
                    "--fcm-base-url",
                    base_url,
                ])
            self.assertEqual(1, blocked_code)
            self.assertEqual([], recorded_fcm)

            # Safe test topic runs validate_only=True then live send to update_notifications_test
            out_buf = io.StringIO()
            err_buf2 = io.StringIO()
            with contextlib.redirect_stdout(out_buf), contextlib.redirect_stderr(err_buf2):
                ok_code = mod.main([
                    "--repo",
                    self.REPO,
                    "--test-notification",
                    "--topic",
                    "update_notifications_test",
                    "--gradle-file",
                    gradle_path,
                    "--oauth-token-url",
                    f"{base_url}/oauth/token",
                    "--fcm-base-url",
                    base_url,
                ])
            self.assertEqual(0, ok_code, msg=out_buf.getvalue() + err_buf2.getvalue())
            self.assertEqual(2, len(recorded_fcm))
            self.assertTrue(recorded_fcm[0].get("validate_only"))
            self.assertNotIn("validate_only", recorded_fcm[1])
            msg = recorded_fcm[1]["message"]
            self.assertEqual("update_notifications_test", msg["topic"])
            self.assertEqual("true", msg["data"]["test_mode"])
            self.assertEqual("22", msg["data"]["version_code"])
            self.assertEqual("1.7.0", msg["data"]["version_name"])
            self.assertEqual("open_app_update", msg["data"]["action"])
            combined = out_buf.getvalue() + err_buf2.getvalue()
            self.assertNotIn(secret_access_token, combined)
            self.assertNotIn("PRIVATE KEY", combined)
        finally:
            server.shutdown()
            server.server_close()
            os.remove(gradle_path)
            if old_sa is None:
                os.environ.pop("FIREBASE_SERVICE_ACCOUNT_JSON", None)
            else:
                os.environ["FIREBASE_SERVICE_ACCOUNT_JSON"] = old_sa

    def test_workflow_isolates_test_fcm_from_production_release(self) -> None:
        workflow = (SCRIPT_DIR.parent / "workflows" / "build.yml").read_text(encoding="utf-8")
        self.assertIn("test_fcm_only", workflow)
        self.assertIn("--test-notification", workflow)
        self.assertIn("--topic update_notifications_test", workflow)
        self.assertIn("--topic update_notifications", workflow)
        self.assertIn("needs.release.outputs.publish_release == 'true'", workflow)

    def test_end_to_end_mock_servers_and_duplicate_guard_without_leaking_secrets(self) -> None:
        pem = _generate_test_rsa_pem()
        secret_access_token = "ya29.super-secret-mock-token-never-log-me"
        sa = {
            "project_id": "studentcc-test",
            "client_email": "firebase-adminsdk@studentcc-test.iam.gserviceaccount.com",
            "private_key": pem,
        }
        sa_b64 = base64.b64encode(json.dumps(sa).encode("utf-8")).decode("ascii")

        state = {
            "release": self._sample_release(),
            "about": self._sample_about(),
            "fcm_calls": 0,
            "marker_uploads": 0,
            "last_fcm_body": None,
        }
        test_case = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:
                return

            def do_HEAD(self) -> None:
                self.send_response(200)
                self.end_headers()

            def do_GET(self) -> None:
                if self.path.endswith(f"/releases/tags/{test_case.TAG}"):
                    body = json.dumps(state["release"]).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(body)
                    return
                if self.path == "/about":
                    body = json.dumps(state["about"]).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(body)
                    return
                self.send_response(404)
                self.end_headers()

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(length).decode("utf-8")
                if self.path == "/oauth/token":
                    test_case.assertIn("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer", raw)
                    params = dict(part.split("=", 1) for part in raw.split("&"))
                    jwt_parts = params["assertion"].replace("%2E", ".").split(".")
                    test_case.assertEqual(3, len(jwt_parts))
                    resp = json.dumps({"access_token": secret_access_token, "token_type": "Bearer"}).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(resp)
                    return
                if self.path == "/v1/projects/studentcc-test/messages:send":
                    test_case.assertEqual(f"Bearer {secret_access_token}", self.headers.get("Authorization"))
                    state["fcm_calls"] += 1
                    state["last_fcm_body"] = json.loads(raw)
                    resp = json.dumps({"name": "projects/studentcc-test/messages/msg-123"}).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(resp)
                    return
                if self.path.startswith("/upload/assets"):
                    state["marker_uploads"] += 1
                    state["release"]["assets"].append({"name": mod.MARKER_ASSET_NAME, "state": "uploaded", "size": 100})
                    self.send_response(201)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(b"{}")
                    return
                self.send_response(404)
                self.end_headers()

        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        base_url = f"http://127.0.0.1:{server.server_port}"
        state["release"]["upload_url"] = f"{base_url}/upload/assets{{?name,label}}"
        state["release"]["assets"][1]["url"] = f"{base_url}/about"

        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        old_env = {k: os.environ.get(k) for k in ("GH_TOKEN", "FIREBASE_SERVICE_ACCOUNT_JSON", "GITHUB_REPOSITORY")}
        try:
            os.environ["GH_TOKEN"] = "ghs_mock_token"
            os.environ["FIREBASE_SERVICE_ACCOUNT_JSON"] = sa_b64
            os.environ["GITHUB_REPOSITORY"] = self.REPO

            stdout = io.StringIO()
            stderr = io.StringIO()
            argv = [
                "--tag",
                self.TAG,
                "--topic",
                "update_notifications",
                "--skip-asset-head-check",
                "--github-api-url",
                base_url,
                "--github-uploads-url",
                base_url,
                "--oauth-token-url",
                f"{base_url}/oauth/token",
                "--fcm-base-url",
                base_url,
            ]
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                code1 = mod.main(argv)
                code2 = mod.main(argv)

            self.assertEqual(0, code1, msg=stdout.getvalue() + stderr.getvalue())
            self.assertEqual(0, code2, msg=stdout.getvalue() + stderr.getvalue())
            self.assertEqual(1, state["fcm_calls"], "Retry must not duplicate notification once marker exists")
            self.assertEqual(1, state["marker_uploads"])
            logs = stdout.getvalue() + stderr.getvalue()
            self.assertNotIn(secret_access_token, logs)
            self.assertNotIn("PRIVATE KEY", logs)
            self.assertEqual("1.7.0", state["last_fcm_body"]["message"]["data"]["version_name"])
        finally:
            server.shutdown()
            server.server_close()
            for k, v in old_env.items():
                if v is None:
                    os.environ.pop(k, None)
                else:
                    os.environ[k] = v


if __name__ == "__main__":
    unittest.main()
