"""FastAPI application entry point for AgentForge AI Service."""

from __future__ import annotations

import logging
import time
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse, Response

from app import db
from app.api.routes import router
from app.config import get_settings
from app.events import get_event_producer
from app.logging_utils import (
    CORRELATION_ID_HEADER,
    configure_json_logging,
    reset_correlation_id,
    resolve_correlation_id,
    set_correlation_id,
)
from app.observability import SlidingWindowRateLimiter, get_metrics
from app.security import resolve_client_ip, verify_internal_api_key

configure_json_logging(level=logging.INFO)

SECURITY_HEADERS: dict[str, str] = {
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
    "Referrer-Policy": "strict-origin-when-cross-origin",
    "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
}

RATE_LIMIT_EXEMPT_PATHS: frozenset[str] = frozenset({"/health", "/metrics"})
INTERNAL_AUTH_EXEMPT_PATHS: frozenset[str] = frozenset({"/health", "/metrics"})


def _apply_security_headers(response: Response) -> None:
    for header, value in SECURITY_HEADERS.items():
        response.headers.setdefault(header, value)


def _extract_client_ip(request: Request, trusted_proxies: frozenset[str]) -> str:
    client_host = request.client.host if request.client else None
    forwarded = request.headers.get("x-forwarded-for")
    return resolve_client_ip(client_host, forwarded, trusted_proxies)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    db.init_pool()
    get_event_producer()
    get_metrics()
    yield
    get_event_producer().close()
    db.close_pool()


def create_app() -> FastAPI:
    settings = get_settings()
    metrics = get_metrics()
    limiter = SlidingWindowRateLimiter(
        max_requests=settings.rate_limit_requests,
        window_seconds=settings.rate_limit_window_seconds,
    )

    app = FastAPI(
        title="AgentForge AI Service",
        version="0.5.0",
        lifespan=lifespan,
    )
    app.state.rate_limiter = limiter
    app.state.metrics = metrics

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    @app.middleware("http")
    async def observability_security_and_rate_limit(request: Request, call_next):
        start = time.monotonic()
        path = request.url.path
        method = request.method
        correlation_id = resolve_correlation_id(request.headers.get(CORRELATION_ID_HEADER))
        request.state.correlation_id = correlation_id
        cid_token = set_correlation_id(correlation_id)

        try:
            if (
                settings.internal_api_key
                and path.startswith("/api/v1/")
                and path not in INTERNAL_AUTH_EXEMPT_PATHS
            ):
                provided_key = request.headers.get("x-internal-api-key")
                if not verify_internal_api_key(provided_key, settings.internal_api_key):
                    elapsed_ms = (time.monotonic() - start) * 1000.0
                    metrics.record_request(method, path, 401, elapsed_ms)
                    response = JSONResponse(
                        status_code=401,
                        content={
                            "error": "unauthorized",
                            "message": "Missing or invalid X-Internal-Api-Key header.",
                        },
                    )
                    _apply_security_headers(response)
                    response.headers[CORRELATION_ID_HEADER] = correlation_id
                    return response

            if settings.rate_limit_enabled and path not in RATE_LIMIT_EXEMPT_PATHS:
                client_ip = _extract_client_ip(request, settings.trusted_proxy_set)
                active_limiter: SlidingWindowRateLimiter = request.app.state.rate_limiter
                allowed, remaining, retry_after = active_limiter.allow(client_ip)
                if not allowed:
                    metrics.record_rate_limit_hit()
                    elapsed_ms = (time.monotonic() - start) * 1000.0
                    metrics.record_request(method, path, 429, elapsed_ms)
                    response = JSONResponse(
                        status_code=429,
                        content={
                            "error": "rate_limit_exceeded",
                            "message": "Too many requests. Please retry later.",
                            "retryAfterSeconds": retry_after,
                        },
                        headers={"Retry-After": str(retry_after)},
                    )
                    _apply_security_headers(response)
                    response.headers[CORRELATION_ID_HEADER] = correlation_id
                    return response
            else:
                remaining = None

            try:
                response = await call_next(request)
            except Exception:
                elapsed_ms = (time.monotonic() - start) * 1000.0
                metrics.record_request(method, path, 500, elapsed_ms)
                raise

            elapsed_ms = (time.monotonic() - start) * 1000.0
            metrics.record_request(method, path, response.status_code, elapsed_ms)
            _apply_security_headers(response)
            response.headers[CORRELATION_ID_HEADER] = correlation_id
            if remaining is not None:
                response.headers["X-RateLimit-Remaining"] = str(remaining)
            return response
        finally:
            reset_correlation_id(cid_token)

    app.include_router(router)
    return app


app = create_app()
