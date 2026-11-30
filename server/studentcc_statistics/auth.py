from typing import Callable
from uuid import UUID
import json

from fastapi import HTTPException, Request

from .config import Settings, is_loopback


TokenVerifier = Callable[[str], str]


def participant_alias(value: str) -> str:
    try:
        alias = UUID(value)
    except (ValueError, AttributeError):
        raise HTTPException(status_code=401, detail="A random per-account UUID4 participant alias is required")
    if alias.version != 4 or str(alias) != value.lower():
        raise HTTPException(status_code=401, detail="A canonical random UUID4 participant alias is required")
    return str(alias)


def firebase_verifier(project_id: str) -> TokenVerifier:
    """Use the Admin SDK to verify signature, issuer, audience, expiry and revocation."""
    try:
        import firebase_admin
        from firebase_admin import auth
    except ImportError as error:
        raise ValueError("Production requires requirements-production.txt and Firebase credentials") from error
    name = f"studentcc-statistics-{project_id}"
    try:
        app = firebase_admin.get_app(name)
    except ValueError:
        app = firebase_admin.initialize_app(options={"projectId": project_id}, name=name)

    def verify(token: str) -> str:
        decoded = auth.verify_id_token(token, app=app, check_revoked=True)
        uid = decoded.get("uid")
        if not isinstance(uid, str) or not uid or len(uid) > 128:
            raise ValueError("Invalid authenticated participant")
        return uid

    return verify


def participant_dependency(settings: Settings, verifier: TokenVerifier | None):
    def participant(request: Request) -> str:
        if settings.auth_mode == "development":
            if request.client is None or not is_loopback(request.client.host):
                raise HTTPException(status_code=403, detail="Development access is restricted to loopback")
            return "development:" + participant_alias(request.headers.get("X-StudentCC-Participant", ""))

        # Verify Firebase first. An alias by itself never authorizes a production write or withdrawal.
        authorization = request.headers.get("Authorization", "")
        scheme, separator, token = authorization.partition(" ")
        if not separator or scheme.lower() != "bearer" or not token or len(token) > 8192:
            raise HTTPException(status_code=401, detail="A Firebase bearer token is required")
        try:
            if verifier is None:
                raise ValueError("Authentication verifier is not configured")
            uid = verifier(token)
            if not isinstance(uid, str) or not uid or len(uid) > 128:
                raise ValueError("Invalid authenticated participant")
        except Exception:
            raise HTTPException(status_code=401, detail="Invalid or expired Firebase authentication")
        alias = participant_alias(request.headers.get("X-StudentCC-Participant", ""))
        # Firebase anonymous UID may be install-wide; the alias separates consent across local accounts.
        return json.dumps(["firebase", settings.firebase_project_id, uid, alias], separators=(",", ":"))

    return participant
