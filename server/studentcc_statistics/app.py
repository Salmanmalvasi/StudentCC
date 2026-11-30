import sqlite3
import hmac
from typing import Annotated

from fastapi import Depends, FastAPI, HTTPException, Query, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from .auth import TokenVerifier, firebase_verifier, participant_dependency
from .config import Settings, is_loopback
from .models import AcademicSummary, Cohort, Contribution, Statistics, Withdrawal
from .store import CourseConflict, StatisticsStore


def create_app(settings: Settings | None = None, *, token_verifier: TokenVerifier | None = None) -> FastAPI:
    settings = settings or Settings.from_environment()
    settings.validate()
    if settings.auth_mode == "production" and token_verifier is None:
        token_verifier = firebase_verifier(settings.firebase_project_id)
    store = StatisticsStore(settings.database_path, settings.participant_secret, settings.min_contributors)
    participant = participant_dependency(settings, token_verifier)
    app = FastAPI(title="StudentCC class statistics", version="1.0.0", redirect_slashes=False)
    app.state.settings = settings
    app.state.store = store

    @app.middleware("http")
    async def local_development_only(request: Request, call_next):
        # Protect development mode even if somebody bypasses the supported CLI and binds Uvicorn externally.
        if settings.auth_mode == "development" and (request.client is None or not is_loopback(request.client.host)):
            return JSONResponse(status_code=403, content={"detail": "Development server accepts loopback clients only"})
        return await call_next(request)

    @app.exception_handler(RequestValidationError)
    async def invalid_request(_request: Request, _error: RequestValidationError):
        # Do not echo rejected bodies, credentials or nonfinite values in validation responses.
        return JSONResponse(status_code=422, content={"detail": "Invalid contribution or cohort parameters"})

    @app.exception_handler(sqlite3.OperationalError)
    async def database_unavailable(_request: Request, _error: sqlite3.OperationalError):
        return JSONResponse(status_code=503, content={"detail": "Class statistics are temporarily unavailable"})

    @app.get("/health")
    def health():
        # Readiness includes the migrated class tally contract.
        with store.connection() as connection:
            connection.execute("SELECT academic_participant_hash FROM contributions LIMIT 1").fetchone()
            connection.execute("SELECT share_class_tally FROM academic_summaries LIMIT 1").fetchone()
        return {"source": "studentcc", "status": "ok", "authMode": settings.auth_mode}

    def serialize_statistics(result: Statistics) -> JSONResponse:
        payload = result.model_dump(exclude_none=True)
        payload["updatedAt"] = result.updatedAt
        return JSONResponse(content=payload)

    @app.get("/v1/class-statistics", response_model=Statistics, response_model_exclude_none=True)
    def statistics(cohort: Annotated[Cohort, Query()]):
        return serialize_statistics(store.statistics(cohort))

    @app.post("/v1/contributions", response_model=Statistics, response_model_exclude_none=True)
    def contribute(contribution: Contribution, identity: Annotated[str, Depends(participant)]):
        try:
            return serialize_statistics(store.contribute(contribution, identity))
        except CourseConflict as error:
            raise HTTPException(status_code=409, detail=str(error))

    @app.delete("/v1/contributions", response_model=Withdrawal)
    async def withdraw(request: Request, identity: Annotated[str, Depends(participant)]):
        if request.query_params or await request.body():
            raise HTTPException(status_code=422, detail="Withdrawal does not accept a body or query parameters")
        deleted, academic_deleted = store.withdraw(identity)
        return Withdrawal(deletedContributions=deleted, deletedAcademicSummaries=academic_deleted)

    @app.post("/v1/academic-summary")
    def academic_summary(summary: AcademicSummary, request: Request,
                         identity: Annotated[str, Depends(participant)]):
        if request.query_params:
            raise HTTPException(status_code=422, detail="Academic summary does not accept query parameters")
        store.save_academic_summary(summary, identity)
        return {"source": "studentcc", "status": "saved"}

    @app.get("/v1/admin/academic-summary")
    def admin_academic_summary(request: Request):
        secret = settings.admin_stats_token or ""
        if len(secret) < 32 or secret == settings.participant_secret:
            raise HTTPException(status_code=503, detail="Owner statistics are not configured")
        supplied = request.headers.get("Authorization", "")
        if not hmac.compare_digest(supplied.encode(), ("Bearer " + secret).encode()):
            raise HTTPException(status_code=401, detail="Owner authentication is required")
        if request.query_params:
            raise HTTPException(status_code=422, detail="Owner statistics do not accept query parameters")
        return store.academic_statistics()

    return app
