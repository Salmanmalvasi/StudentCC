#!/usr/bin/env python3
"""Verify a published production GitHub release and send one FCM HTTP v1 topic notification."""

from __future__ import annotations

import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

DEFAULT_TOPIC = "update_notifications"
TEST_TOPIC = "update_notifications_test"
MARKER_ASSET_NAME = "fcm-notified.json"
DEFAULT_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token"


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def parse_service_account(raw_value: str) -> dict[str, Any]:
    """Parse raw or Base64-encoded Firebase service account JSON without exposing secrets."""
    text = (raw_value or "").strip()
    if not text:
        raise ValueError("FIREBASE_SERVICE_ACCOUNT_JSON is missing or empty.")

    if not text.startswith("{"):
        try:
            text = base64.b64decode("".join(text.split()), validate=True).decode("utf-8").strip()
        except Exception as exc:
            raise ValueError("FIREBASE_SERVICE_ACCOUNT_JSON is neither valid JSON nor valid Base64.") from exc

    try:
        parsed = json.loads(text)
    except json.JSONDecodeError as exc:
        raise ValueError("FIREBASE_SERVICE_ACCOUNT_JSON is malformed JSON.") from exc

    for field in ("project_id", "client_email", "private_key"):
        value = parsed.get(field)
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"Service account JSON is missing required field: {field}")

    if "BEGIN " not in parsed["private_key"]:
        raise ValueError("Service account private_key is not in PEM format.")

    return parsed


def sign_rs256_jwt(service_account: dict[str, Any], token_uri: str | None = None, now: int | None = None) -> str:
    """Create a short-lived RS256 OAuth2 JWT assertion using OpenSSL."""
    issued_at = int(time.time()) if now is None else int(now)
    audience = (token_uri or service_account.get("token_uri") or DEFAULT_TOKEN_URI).strip()

    header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}, separators=(",", ":")).encode("utf-8"))
    claims = _b64url(
        json.dumps(
            {
                "iss": service_account["client_email"].strip(),
                "sub": service_account["client_email"].strip(),
                "scope": DEFAULT_SCOPE,
                "aud": audience,
                "iat": issued_at,
                "exp": issued_at + 3600,
            },
            separators=(",", ":"),
        ).encode("utf-8")
    )
    signing_input = f"{header}.{claims}".encode("ascii")

    private_key_pem = service_account["private_key"].replace("\\n", "\n")
    key_fd, key_path = tempfile.mkstemp(prefix="fcm-sa-", suffix=".pem")
    try:
        os.chmod(key_path, 0o600)
        with os.fdopen(key_fd, "w", encoding="utf-8") as handle:
            handle.write(private_key_pem)
        proc = subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", key_path],
            input=signing_input,
            capture_output=True,
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout:
            raise RuntimeError("Failed to sign OAuth JWT assertion with OpenSSL.")
        signature = _b64url(proc.stdout)
        return f"{header}.{claims}.{signature}"
    finally:
        try:
            os.remove(key_path)
        except OSError:
            pass


def fetch_oauth_access_token(
    service_account: dict[str, Any],
    oauth_token_url: str | None = None,
    timeout: int = 30,
) -> str:
    """Exchange a signed service-account JWT for an OAuth2 access token."""
    audience = (oauth_token_url or service_account.get("token_uri") or DEFAULT_TOKEN_URI).strip()
    assertion = sign_rs256_jwt(service_account, token_uri=audience)
    body = urllib.parse.urlencode(
        {
            "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
            "assertion": assertion,
        }
    ).encode("utf-8")
    request = urllib.request.Request(
        audience,
        data=body,
        headers={"Content-Type": "application/x-www-form-urlencoded", "User-Agent": "StudentCC-release-notifier"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.load(response)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"OAuth token exchange failed with HTTP {exc.code}.") from exc

    access_token = payload.get("access_token")
    if not isinstance(access_token, str) or not access_token.strip():
        raise RuntimeError("OAuth response did not include a valid access_token.")
    return access_token.strip()


def _github_headers(gh_token: str | None, accept: str = "application/vnd.github+json") -> dict[str, str]:
    headers = {"Accept": accept, "User-Agent": "StudentCC-release-notifier"}
    if gh_token:
        headers["Authorization"] = f"Bearer {gh_token}"
    return headers


def _http_get_json(url: str, headers: dict[str, str], timeout: int = 30) -> Any:
    request = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return json.load(response)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"GitHub GET failed ({exc.code}) for {url}") from exc


def _verify_asset_reachable(url: str, timeout: int = 30) -> None:
    """Ensure the public release APK URL resolves (HEAD with Range fallback)."""
    for method, extra_headers in (
        ("HEAD", {"User-Agent": "StudentCC-release-notifier"}),
        ("GET", {"User-Agent": "StudentCC-release-notifier", "Range": "bytes=0-0"}),
    ):
        req = urllib.request.Request(url, headers=extra_headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                if 200 <= resp.status < 400:
                    return
        except urllib.error.HTTPError as exc:
            if method == "HEAD" and exc.code in (400, 403, 405):
                continue
            raise RuntimeError(f"Release asset check failed with HTTP {exc.code} for {url}") from exc
    raise RuntimeError(f"Release asset could not be verified at {url}")


def validate_release_and_metadata(
    release: dict[str, Any],
    about: dict[str, Any],
    repo: str,
    expected_tag: str,
) -> dict[str, Any]:
    """Validate that a GitHub release is a complete, stable production release with APK & metadata."""
    if release.get("draft"):
        raise ValueError(f"Refusing to notify for draft release {expected_tag}.")
    if release.get("prerelease"):
        raise ValueError(f"Refusing to notify for prerelease {expected_tag}.")

    tag_name = str(release.get("tag_name") or "").strip()
    if tag_name != expected_tag:
        raise ValueError(f"Release tag mismatch: expected {expected_tag}, found {tag_name or '<empty>'}.")

    assets = release.get("assets") or []
    apk_asset = next((a for a in assets if str(a.get("name", "")).lower() == "studentcc.apk"), None)
    if not apk_asset:
        raise ValueError(f"Release {expected_tag} is missing the StudentCC.apk asset.")
    if apk_asset.get("state") not in (None, "uploaded"):
        raise ValueError(f"StudentCC.apk on release {expected_tag} is not uploaded yet (state={apk_asset.get('state')}).")
    if int(apk_asset.get("size") or 0) <= 0:
        raise ValueError(f"StudentCC.apk on release {expected_tag} has invalid size.")

    about_asset = next((a for a in assets if a.get("name") == "about.json"), None)
    if not about_asset:
        raise ValueError(f"Release {expected_tag} is missing the about.json asset.")
    if about_asset.get("state") not in (None, "uploaded"):
        raise ValueError(f"about.json on release {expected_tag} is not uploaded yet.")
    if int(about_asset.get("size") or 0) <= 0:
        raise ValueError(f"about.json on release {expected_tag} has invalid size.")

    expected_prefix = f"https://github.com/{repo}/releases/download/{expected_tag}/".lower()
    download_url = str(apk_asset.get("browser_download_url") or "").strip()
    if not download_url.lower().startswith(expected_prefix) or not download_url.lower().endswith(".apk"):
        raise ValueError(f"Untrusted APK asset download URL: {download_url}")

    about_tag = str(about.get("tagName") or "").strip()
    if about_tag != expected_tag:
        raise ValueError(f"about.json tagName ({about_tag}) does not match release tag ({expected_tag}).")

    version_code = int(about.get("versionCode") or 0)
    version_name = str(about.get("versionName") or "").strip()
    if version_code <= 0 or not re.fullmatch(r"\d+\.\d+\.\d+", version_name):
        raise ValueError(f"about.json has invalid versionCode={version_code} or versionName={version_name!r}.")

    sha256 = str(about.get("sha256") or "").strip().lower()
    if not re.fullmatch(r"[a-f0-9]{64}", sha256):
        raise ValueError("about.json is missing a valid 64-character sha256 digest.")

    asset_digest = str(apk_asset.get("digest") or "").strip().lower()
    if asset_digest.startswith("sha256:") and asset_digest[7:] != sha256:
        raise ValueError("StudentCC.apk digest does not match about.json sha256.")

    min_supported = int(about.get("minimumSupportedVersionCode") or 0)
    if min_supported < 0:
        min_supported = 0

    return {
        "release_id": release.get("id"),
        "upload_url": release.get("upload_url"),
        "apk_download_url": download_url,
        "tag_name": tag_name,
        "version_code": version_code,
        "version_name": version_name,
        "sha256": sha256,
        "minimum_supported_version_code": min_supported,
        "mandatory": min_supported > 0,
    }


def has_notification_marker(release: dict[str, Any]) -> bool:
    return any(asset.get("name") == MARKER_ASSET_NAME for asset in (release.get("assets") or []))


def build_fcm_payload(metadata: dict[str, Any], topic: str) -> dict[str, Any]:
def extract_gradle_version_info(gradle_path: str) -> dict[str, Any]:
    """Read versionCode and versionName from app/build.gradle for safe test payloads."""
    with open(gradle_path, encoding="utf-8") as handle:
        source = handle.read()
    code = re.search(r"^\s*versionCode\s+(\d+)\s*$", source, re.M)
    name = re.search(r'^\s*versionName\s+"(\d+\.\d+\.\d+)"\s*$', source, re.M)
    if not code or not name:
        raise ValueError(f"Could not extract versionCode and versionName from {gradle_path}")
    version_code = int(code.group(1))
    version_name = name.group(1)
    return {
        "tag_name": f"v{version_name}",
        "version_code": version_code,
        "version_name": version_name,
        "minimum_supported_version_code": 0,
        "mandatory": False,
    }


def build_fcm_payload(metadata: dict[str, Any], topic: str, *, test_mode: bool = False) -> dict[str, Any]:
    """Build a data-only high-priority FCM HTTP v1 payload compatible with VTOPFirebaseMessagingService."""
    version_name = metadata["version_name"]
    version_code = metadata["version_code"]
    tag_name = metadata["tag_name"]
    min_supported = int(metadata.get("minimum_supported_version_code") or 0)
    mandatory = min_supported > 0

    title = f"StudentCC v{version_name} Available!"
    if mandatory:
    if test_mode:
        title = f"[Test] StudentCC v{version_name} Available!"
        body = (
            f"Test update notification for StudentCC v{version_name} (code {version_code}). "
            "Tap to verify the in-app update flow."
        )
    elif mandatory:
        title = f"StudentCC v{version_name} Available!"
        body = (
            f"Important StudentCC v{version_name} update is available. "
            "Update now to continue using the app with the latest fixes and improvements."
        )
    else:
        title = f"StudentCC v{version_name} Available!"
        body = (
            f"A new version of StudentCC (v{version_name}) is available. "
            "Update now to get the latest features, improvements and bug fixes."
        )

    data = {
        "type": "app_update",
        "action": "open_app_update",
        "title": title,
        "body": body,
        "version_name": str(version_name),
        "version_code": str(version_code),
        "tag_name": str(tag_name),
        "minimum_supported_version_code": str(min_supported),
        "mandatory": "true" if mandatory else "false",
        "priority": "high",
        "click_action": "com.salmanmalvasi.studentcc.ACTION_APP_UPDATE",
    }
    if test_mode:
        data["test_mode"] = "true"

    return {
        "message": {
            "topic": topic.strip(),
            "android": {
                "priority": "high",
                "ttl": "604800s",
            },
            "data": {
                "type": "app_update",
                "action": "open_app_update",
                "title": title,
                "body": body,
                "version_name": str(version_name),
                "version_code": str(version_code),
                "tag_name": str(tag_name),
                "minimum_supported_version_code": str(min_supported),
                "mandatory": "true" if mandatory else "false",
                "priority": "high",
                "click_action": "com.salmanmalvasi.studentcc.ACTION_APP_UPDATE",
            },
            "data": data,
        }
    }


def send_fcm_message(
    project_id: str,
    access_token: str,
    payload: dict[str, Any],
    fcm_base_url: str = "https://fcm.googleapis.com",
    timeout: int = 30,
    validate_only: bool = False,
) -> dict[str, Any]:
    endpoint = f"{fcm_base_url.rstrip('/')}/v1/projects/{project_id}/messages:send"
    body = json.dumps(payload).encode("utf-8")
    wire_payload = dict(payload)
    if validate_only:
        wire_payload["validate_only"] = True
    body = json.dumps(wire_payload).encode("utf-8")
    request = urllib.request.Request(
        endpoint,
        data=body,
        headers={
            "Authorization": f"Bearer {access_token}",
            "Content-Type": "application/json; charset=UTF-8",
            "User-Agent": "StudentCC-release-notifier",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            result = json.load(response)
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"FCM HTTP v1 send failed with HTTP {exc.code}.") from exc

    if not isinstance(result, dict) or not result.get("name"):
        raise RuntimeError("FCM HTTP v1 response did not return a message name.")
    return result


def upload_notification_marker(
    release: dict[str, Any],
    repo: str,
    gh_token: str,
    topic: str,
    message_name: str,
    tag_name: str,
    github_uploads_url: str | None = None,
    timeout: int = 30,
) -> None:
    """Attach a small marker asset to the release so workflow retries never send duplicates."""
    raw_upload_url = str(release.get("upload_url") or "")
    if raw_upload_url:
        upload_base = raw_upload_url.split("{", 1)[0]
    else:
        base = (github_uploads_url or "https://uploads.github.com").rstrip("/")
        upload_base = f"{base}/repos/{repo}/releases/{release['id']}/assets"

    separator = "&" if "?" in upload_base else "?"
    target_url = f"{upload_base}{separator}name={urllib.parse.quote(MARKER_ASSET_NAME)}"
    marker = {
        "tagName": tag_name,
        "topic": topic,
        "messageName": message_name,
        "notifiedAt": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "payloadSha256": hashlib.sha256(f"{tag_name}:{topic}:{message_name}".encode("utf-8")).hexdigest(),
    }
    request = urllib.request.Request(
        target_url,
        data=(json.dumps(marker, indent=2) + "\n").encode("utf-8"),
        headers={
            "Authorization": f"Bearer {gh_token}",
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
            "User-Agent": "StudentCC-release-notifier",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            if response.status not in (200, 201):
                raise RuntimeError(f"Unexpected status {response.status} uploading {MARKER_ASSET_NAME}.")
    except urllib.error.HTTPError as exc:
        if exc.code == 422:
            # Already exists on the release.
            return
        raise RuntimeError(f"Failed uploading {MARKER_ASSET_NAME} (HTTP {exc.code}).") from exc


def run_test_notification(args: argparse.Namespace) -> int:
    topic = args.topic.strip()
    if topic == DEFAULT_TOPIC:
        raise ValueError("Refusing to send a test notification to production topic 'update_notifications'.")

    metadata = extract_gradle_version_info(args.gradle_file)
    payload = build_fcm_payload(metadata, topic, test_mode=True)
    if args.dry_run:
        print(f"DRY RUN prepared test notification (versionCode={metadata['version_code']}, topic={topic}).")
        print(json.dumps(payload, indent=2))
        return 0

    service_account = parse_service_account(os.environ.get("FIREBASE_SERVICE_ACCOUNT_JSON", ""))
    access_token = fetch_oauth_access_token(service_account, oauth_token_url=args.oauth_token_url)
    project_id = service_account["project_id"].strip()

    validation = send_fcm_message(
        project_id=project_id,
        access_token=access_token,
        payload=payload,
        fcm_base_url=args.fcm_base_url,
        validate_only=True,
    )
    print(f"Validated FCM HTTP v1 auth and permissions for project '{project_id}' (dry-run id={validation.get('name')}).")
    if args.validate_only:
        return 0

    result = send_fcm_message(
        project_id=project_id,
        access_token=access_token,
        payload=payload,
        fcm_base_url=args.fcm_base_url,
        validate_only=False,
    )
    print(f"Sent safe FCM test notification to topic '{topic}' (message={result.get('name', '')}).")
    return 0


def run_notification(args: argparse.Namespace) -> int:
    if args.test_notification:
        return run_test_notification(args)
    if not args.tag:
        raise ValueError("--tag is required unless --test-notification is set.")

    gh_token = os.environ.get("GH_TOKEN", "").strip()
    api_base = args.github_api_url.rstrip("/")
    release_url = f"{api_base}/repos/{args.repo}/releases/tags/{urllib.parse.quote(args.tag)}"
    release = _http_get_json(release_url, _github_headers(gh_token))

    if has_notification_marker(release) and not args.force:
        print(f"Notification marker {MARKER_ASSET_NAME} already present on {args.tag}; skipping duplicate broadcast.")
        return 0

    about_asset = next((a for a in (release.get("assets") or []) if a.get("name") == "about.json"), None)
    if not about_asset:
        raise ValueError(f"Release {args.tag} is missing about.json.")

    about_headers = _github_headers(gh_token, accept="application/octet-stream")
    about_url = about_asset.get("url") or about_asset.get("browser_download_url")
    about = _http_get_json(about_url, about_headers)

    metadata = validate_release_and_metadata(release, about, args.repo, args.tag)
    if not args.skip_asset_head_check:
        _verify_asset_reachable(metadata["apk_download_url"])

    payload = build_fcm_payload(metadata, args.topic)
    if args.dry_run:
        print(f"DRY RUN verified release {args.tag} (versionCode={metadata['version_code']}, topic={args.topic}).")
        print(json.dumps(payload, indent=2))
        return 0

    service_account = parse_service_account(os.environ.get("FIREBASE_SERVICE_ACCOUNT_JSON", ""))
    access_token = fetch_oauth_access_token(service_account, oauth_token_url=args.oauth_token_url)
    result = send_fcm_message(
        project_id=service_account["project_id"].strip(),
        access_token=access_token,
        payload=payload,
        fcm_base_url=args.fcm_base_url,
        validate_only=args.validate_only,
    )
    message_name = str(result.get("name", ""))
    if args.validate_only:
        print(f"Validated FCM HTTP v1 payload for {args.tag} on topic '{args.topic}' without sending (name={message_name}).")
        return 0
    print(f"Sent FCM update notification for {args.tag} to topic '{args.topic}' (message={message_name}).")

    if args.topic == DEFAULT_TOPIC and gh_token:
        upload_notification_marker(
            release=release,
            repo=args.repo,
            gh_token=gh_token,
            topic=args.topic,
            message_name=message_name,
            tag_name=args.tag,
            github_uploads_url=args.github_uploads_url,
        )
        print(f"Recorded {MARKER_ASSET_NAME} on release {args.tag} to prevent duplicate notifications.")

    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Send FCM HTTP v1 topic notification for a StudentCC release.")
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""), help="GitHub repo (owner/name)")
    parser.add_argument("--tag", required=True, help="Published GitHub release tag (e.g. v1.7.0)")
    parser.add_argument("--tag", required=False, help="Published GitHub release tag (e.g. v1.7.0)")
    parser.add_argument("--topic", default=DEFAULT_TOPIC, help="FCM topic (default: update_notifications)")
    parser.add_argument("--test-notification", action="store_true", help="Send a safe test notification using app/build.gradle version info (refuses production topic)")
    parser.add_argument("--gradle-file", default="app/build.gradle", help="Path to app/build.gradle when --test-notification is set")
    parser.add_argument("--validate-only", action="store_true", help="Use FCM HTTP v1 validate_only=true to verify auth/permissions without delivering")
    parser.add_argument("--dry-run", action="store_true", help="Verify release and print payload without sending")
    parser.add_argument("--force", action="store_true", help="Ignore existing fcm-notified.json marker")
    parser.add_argument("--skip-asset-head-check", action="store_true", help="Skip live HTTP check of APK URL")
    parser.add_argument("--github-api-url", default=os.environ.get("GITHUB_API_URL", "https://api.github.com"))
    parser.add_argument("--github-uploads-url", default="https://uploads.github.com")
    parser.add_argument("--oauth-token-url", default=None)
    parser.add_argument("--fcm-base-url", default="https://fcm.googleapis.com")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.repo:
    if not args.repo and not args.test_notification:
        parser.error("--repo or GITHUB_REPOSITORY is required.")
    if not re.fullmatch(r"[A-Za-z0-9-_.~%]+", args.topic.strip()):
        parser.error("Invalid FCM topic name.")
    try:
        return run_notification(args)
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
