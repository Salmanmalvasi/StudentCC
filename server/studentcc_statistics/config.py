from dataclasses import dataclass
import ipaddress
import os
from pathlib import Path
import secrets


def is_loopback(host: str) -> bool:
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return host.lower() == "localhost"


@dataclass(frozen=True)
class Settings:
    database_path: Path
    participant_secret: str
    auth_mode: str = "production"
    bind_host: str = "127.0.0.1"
    port: int = 8766
    min_contributors: int = 1
    firebase_project_id: str | None = None
    admin_stats_token: str | None = None

    def validate(self) -> None:
        if self.auth_mode not in {"development", "production"}:
            raise ValueError("STUDENTCC_STATS_AUTH_MODE must be development or production")
        if len(self.participant_secret) < 32:
            raise ValueError("Participant HMAC secret must contain at least 32 characters")
        if self.min_contributors != 1:
            raise ValueError("Statistics must be shown from one contributor; a sample gate is not supported")
        if not 1 <= self.port <= 65535:
            raise ValueError("Invalid server port")
        if self.auth_mode == "development" and not is_loopback(self.bind_host):
            raise ValueError("Development participant headers are allowed only on a loopback server")
        if self.auth_mode == "production" and not self.firebase_project_id:
            raise ValueError("Production requires STUDENTCC_STATS_FIREBASE_PROJECT_ID and verified Firebase tokens")

    @classmethod
    def from_environment(cls, *, host: str | None = None, port: int | None = None,
                         database_path: str | None = None, auth_mode: str | None = None) -> "Settings":
        mode = auth_mode or os.environ.get("STUDENTCC_STATS_AUTH_MODE", "production")
        default_path = Path.home() / ".local" / "share" / "studentcc" / "statistics-dev.sqlite3"
        path = Path(database_path or os.environ.get("STUDENTCC_STATS_DB", str(default_path))).expanduser()
        secret = os.environ.get("STUDENTCC_STATS_PARTICIPANT_SECRET", "")
        if not secret and mode == "development":
            secret = _development_secret(path.with_suffix(".secret"))
        settings = cls(database_path=path, participant_secret=secret, auth_mode=mode,
                       bind_host=host or os.environ.get("STUDENTCC_STATS_HOST", "127.0.0.1"),
                       port=port if port is not None else int(os.environ.get("STUDENTCC_STATS_PORT", os.environ.get("PORT", "8766"))),
                       firebase_project_id=os.environ.get("STUDENTCC_STATS_FIREBASE_PROJECT_ID"),
                       admin_stats_token=os.environ.get("STUDENTCC_STATS_ADMIN_TOKEN"))
        settings.validate()
        return settings


def _development_secret(path: Path) -> str:
    """Persist an owner-readable local secret so restart does not create duplicate identities."""
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        descriptor = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    except FileExistsError:
        return path.read_text(encoding="utf-8").strip()
    with os.fdopen(descriptor, "w", encoding="utf-8") as file:
        value = secrets.token_hex(32)
        file.write(value)
        return value
